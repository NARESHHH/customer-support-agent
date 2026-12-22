package com.customersupport.agent.tickets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.customersupport.agent.StubAiTestConfiguration;
import com.customersupport.agent.audit.AuditingToolCallback;
import com.customersupport.agent.audit.ToolAuditRepository;
import io.micrometer.core.instrument.MeterRegistry;
import com.customersupport.agent.security.JwtTestSupport;
import com.customersupport.agent.tools.CustomerIdentity;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
		"support.security.jwt.secret=test-integration-jwt-secret-replace-me-0123456789",
		"support.rate-limit.requests-per-minute=1000",
		"support.kb.ingest-on-startup=false",
		"support.cache.enabled=false",
		"spring.docker.compose.enabled=false",
		"spring.autoconfigure.exclude="
				+ "org.springframework.ai.model.ollama.autoconfigure.OllamaApiAutoConfiguration,"
				+ "org.springframework.ai.model.ollama.autoconfigure.OllamaChatAutoConfiguration,"
				+ "org.springframework.ai.model.ollama.autoconfigure.OllamaEmbeddingAutoConfiguration,"
				+ "org.springframework.ai.model.ollama.autoconfigure.OllamaDecisionAutoConfiguration"
})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
@Import(StubAiTestConfiguration.class)
@ActiveProfiles("dev")
class TicketWorkflowIntegrationTest {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("pgvector/pgvector:pg17");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private TicketWorkflowService ticketWorkflowService;

	@Autowired
	private ToolAuditRepository toolAuditRepository;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private MeterRegistry meterRegistry;

	@Value("${support.demo.password}")
	private String demoPassword;

	private String averyJwt;
	private String jordanJwt;

	@BeforeEach
	void resetDataAndAuthenticate() throws Exception {
		jdbcClient.sql("delete from tool_audit_log").update();
		jdbcClient.sql("delete from ticket_drafts").update();
		jdbcClient.sql("delete from tickets").update();
		averyJwt = JwtTestSupport.token(mockMvc, "avery", demoPassword);
		jordanJwt = JwtTestSupport.token(mockMvc, "jordan", demoPassword);
	}

	@Test
	void confirmsDraftOnceAndReturnsTheExistingTicketOnRetry() throws Exception {
		double confirmedBefore = meterRegistry.counter("support.tickets.confirmed").count();
		var draft = draft("avery", "ACC-1001");

		var created = confirm(averyJwt, draft.draftId())
				.andExpect(status().isCreated())
				.andReturn();
		var ticketId = objectMapper.readTree(created.getResponse().getContentAsString()).get("ticketId").asString();

		var repeated = confirm(averyJwt, draft.draftId())
				.andExpect(status().isOk())
				.andReturn();
		var repeatedTicketId =
				objectMapper.readTree(repeated.getResponse().getContentAsString()).get("ticketId").asString();

		assertThat(repeatedTicketId).isEqualTo(ticketId);
		assertThat(count("select count(*) from tickets")).isEqualTo(1);
		assertThat(count("select count(*) from ticket_drafts where status = 'CONFIRMED'")).isEqualTo(1);
		assertThat(meterRegistry.counter("support.tickets.confirmed").count()).isEqualTo(confirmedBefore + 1);
	}

	@Test
	void serializesConcurrentConfirmationsIntoOneTicket() throws Exception {
		var draft = draft("avery", "ACC-1001");
		var start = new CountDownLatch(1);
		var executor = Executors.newFixedThreadPool(2);
		try {
			var first = executor.submit(() -> confirmConcurrently(start, draft.draftId()));
			var second = executor.submit(() -> confirmConcurrently(start, draft.draftId()));
			start.countDown();

			assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(201, 200);
			assertThat(count("select count(*) from tickets")).isEqualTo(1);
		}
		finally {
			executor.shutdownNow();
		}
	}

	@Test
	void hidesDraftsFromOtherAccountsAndRejectsExpiredDrafts() throws Exception {
		var draft = draft("avery", "ACC-1001");

		confirm(jordanJwt, draft.draftId())
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.detail").value("Ticket draft not found"));
		assertThat(count("select count(*) from tickets")).isZero();

		jdbcClient.sql("update ticket_drafts set expires_at = :expiresAt where draft_id = :draftId")
				.param("expiresAt", java.sql.Timestamp.from(Instant.now().minusSeconds(1)))
				.param("draftId", draft.draftId())
				.update();
		confirm(averyJwt, draft.draftId())
				.andExpect(status().isGone())
				.andExpect(jsonPath("$.detail").value("Ticket draft has expired."));
	}

	@Test
	void listsOnlyTheSignedInCustomersTickets() throws Exception {
		var averyDraft = draft("avery", "ACC-1001");
		var jordanDraft = draft("jordan", "ACC-1002");
		confirm(averyJwt, averyDraft.draftId()).andExpect(status().isCreated());
		confirm(jordanJwt, jordanDraft.draftId()).andExpect(status().isCreated());

		mockMvc.perform(get("/api/v1/tickets").header("Authorization", "Bearer " + averyJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].accountId").value("ACC-1001"));
		mockMvc.perform(get("/api/v1/tickets").header("Authorization", "Bearer " + jordanJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].accountId").value("ACC-1002"));
	}

	@Test
	void wrappedToolCallbackWritesAuditContextToTheDatabase() {
		ToolCallback delegate = new ToolCallback() {
			@Override
			public ToolDefinition getToolDefinition() {
				return ToolDefinition.builder()
						.name("integrationTool")
						.description("An integration callback.")
						.inputSchema("{}")
						.build();
			}

			@Override
			public String call(String arguments) {
				return "{\"found\":true,\"message\":\"Recorded.\"}";
			}
		};
		var callback = new AuditingToolCallback(delegate, toolAuditRepository, objectMapper, meterRegistry);
		var identity = new CustomerIdentity("avery", "ACC-1001", "conversation-audit");

		assertThat(callback.call("{\"value\":\"sample\"}", new ToolContext(Map.of(CustomerIdentity.KEY, identity))))
				.contains("Recorded");

		assertThat(count("select count(*) from tool_audit_log")).isEqualTo(1);
		assertThat(jdbcClient.sql("select username from tool_audit_log").query(String.class).single())
				.isEqualTo("avery");
		assertThat(jdbcClient.sql("select account_id from tool_audit_log").query(String.class).single())
				.isEqualTo("ACC-1001");
		assertThat(jdbcClient.sql("select conversation_id from tool_audit_log").query(String.class).single())
				.isEqualTo("conversation-audit");
		assertThat(jdbcClient.sql("select tool_name from tool_audit_log").query(String.class).single())
				.isEqualTo("integrationTool");
		assertThat(jdbcClient.sql("select arguments from tool_audit_log").query(String.class).single())
				.isEqualTo("{\"value\":\"sample\"}");
		assertThat(jdbcClient.sql("select success from tool_audit_log").query(Boolean.class).single()).isTrue();
		assertThat(jdbcClient.sql("select result_message from tool_audit_log").query(String.class).single())
				.isEqualTo("Recorded.");
		assertThat(jdbcClient.sql("select duration_ms from tool_audit_log").query(Long.class).single()).isNotNegative();
	}

	private TicketDraft draft(String username, String accountId) {
		return ticketWorkflowService.draft(
				new CustomerIdentity(username, accountId, UUID.randomUUID().toString()),
				"connectivity",
				"Intermittent connection");
	}

	private org.springframework.test.web.servlet.ResultActions confirm(String token, String draftId)
			throws Exception {
		return mockMvc.perform(post("/api/v1/tickets/drafts/" + draftId + "/confirm")
				.header("Authorization", "Bearer " + token));
	}

	private int confirmConcurrently(CountDownLatch start, String draftId) throws Exception {
		start.await();
		return confirm(averyJwt, draftId).andReturn().getResponse().getStatus();
	}

	private long count(String sql) {
		return jdbcClient.sql(sql).query(Long.class).single();
	}
}
