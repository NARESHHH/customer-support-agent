package com.customersupport.agent.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.customersupport.agent.StubAiTestConfiguration;
import com.customersupport.agent.SupportTestProperties;
import com.customersupport.agent.cache.SemanticCacheRepository;
import com.customersupport.agent.config.SupportProperties;
import com.customersupport.agent.support.AccountRepository;
import com.customersupport.agent.support.TicketRepository;
import com.customersupport.agent.security.JwtTestSupport;
import com.customersupport.agent.cache.CacheabilityTracker;
import com.customersupport.agent.escalation.EscalationService;
import com.customersupport.agent.tools.CustomerIdentity;
import com.customersupport.agent.tools.CustomerSupportTools;
import com.customersupport.agent.tools.PendingActions;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.ai.chat.messages.Message;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.ai.chat.model.ToolContext;

@SpringBootTest(
		properties = {
				"support.security.jwt.secret=${test.jwt-seed}",
				"test.jwt-seed=test-integration-jwt-secret-replace-me-0123456789",
				"support.rate-limit.requests-per-minute=1000",
				"support.ai.fallback-model=test-fallback-model",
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
class AgentIntegrationTest {

	private static final String CONVERSATION_ID = "727977b7-0b55-456e-96e8-9e2f3845ad6b";

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("pgvector/pgvector:pg17");

	@Autowired
	private KnowledgeBaseIngestor ingestor;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private TicketRepository ticketRepository;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private MockMvc mockMvc;

	@Value("${support.demo.password}")
	private String demoPassword;

	@Autowired
	private AtomicReference<List<Message>> capturedPrompt;

	@Autowired
	private AtomicBoolean chatModelFailing;

	@Autowired
	private AtomicReference<String> routerResponse;

	@Autowired
	private AtomicInteger chatModelCalls;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Autowired
	private SupportProperties properties;

	@Autowired
	private VectorStore vectorStore;

	@Autowired
	private ResourcePatternResolver resourcePatternResolver;

	@Autowired
	private SemanticCacheRepository semanticCacheRepository;

	@Autowired
	private MeterRegistry meterRegistry;

	@Autowired
	private CustomerSupportTools supportTools;

	@Autowired
	private EscalationService escalationService;

	private final JsonMapper jsonMapper = JsonMapper.builder().build();
	private String averyJwt;

	@BeforeEach
	void authenticate() throws Exception {
		jdbcClient.sql("delete from escalations").update();
		jdbcClient.sql("delete from ai_session").update();
		routerResponse.set("{\"specialist\":\"GENERAL\",\"confidence\":0.9,\"reason\":\"General support request.\"}");
		chatModelFailing.set(false);
		chatModelCalls.set(0);
		averyJwt = JwtTestSupport.token(mockMvc, "avery", demoPassword);
	}

	@Test
	void flywaySeedsSupportRepositoriesAndTickets() {
		assertThat(accountRepository.findById("ACC-1001")).isPresent();
		assertThat(accountRepository.findById("UNKNOWN")).isEmpty();

		var ticket = ticketRepository.create(
				"ACC-1001", "connectivity", "Intermittent service", "avery", CONVERSATION_ID);

		assertThat(ticket.ticketId()).isNotBlank();
		assertThat(ticket.status()).isEqualTo("OPEN");
	}

	@Test
	void ingestsKnowledgeBaseOnceAndSkipsUnchangedDocuments() {
		var firstRun = ingestor.ingest();
		var countAfterFirstRun = count("select count(*) from kb_documents");
		var secondRun = ingestor.ingest();
		var countAfterSecondRun = count("select count(*) from kb_documents");
		var vectorCount = count("select count(*) from vector_store");

		assertThat(firstRun).isEqualTo(5);
		assertThat(secondRun).isZero();
		assertThat(countAfterFirstRun).isEqualTo(5);
		assertThat(countAfterSecondRun).isEqualTo(countAfterFirstRun);
		assertThat(vectorCount).isPositive();
	}

	@Test
	void changingEmbeddingModelIdReingestsDocumentsAndClearsCache() {
		ingestor.ingest();
		var originalHash = jdbcClient.sql("""
						select content_hash from kb_documents
						where source_filename = 'billing-faq.md'
						""")
				.query(String.class)
				.single();
		var embedding = new float[768];
		semanticCacheRepository.store(
				"cache question",
				"cache answer",
				embedding,
				"old-model-cache",
				Instant.now(),
				Instant.now().plusSeconds(3600));

		var changedIngestor = new KnowledgeBaseIngestor(
				jdbcClient,
				vectorStore,
				resourcePatternResolver,
				SupportTestProperties.withEmbeddingModelId(properties, "ollama/changed-embedding"),
				semanticCacheRepository);

		assertThat(changedIngestor.ingest()).isEqualTo(5);
		assertThat(jdbcClient.sql("""
						select content_hash from kb_documents
						where source_filename = 'billing-faq.md'
						""")
				.query(String.class)
				.single()).isNotEqualTo(originalHash);
		assertThat(jdbcClient.sql("select count(*) from semantic_cache").query(Long.class).single()).isZero();
	}

	@Test
	void chatEndpointUsesPersistentConversationHistoryWithStubModels() throws Exception {
		mockMvc.perform(post("/api/v1/chat")
						.header("Authorization", "Bearer " + averyJwt)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"My first message"}
								""".formatted(CONVERSATION_ID)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.answer").value(StubAiTestConfiguration.STUB_ANSWER))
				.andExpect(jsonPath("$.conversationId").value(CONVERSATION_ID));

		mockMvc.perform(post("/api/v1/chat")
						.header("Authorization", "Bearer " + averyJwt)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"What did I ask you first?"}
								""".formatted(CONVERSATION_ID)))
				.andExpect(status().isOk());

		assertThat(capturedPrompt.get())
				.anySatisfy(message -> assertThat(message.getText()).contains("My first message"));
		assertThat(capturedPrompt.get())
				.anySatisfy(message -> assertThat(message.getText()).contains(StubAiTestConfiguration.STUB_ANSWER));
	}

	@Test
	void billingRouteUsesTheBillingSpecialistPrompt() throws Exception {
		routerResponse.set("{\"specialist\":\"BILLING\",\"confidence\":0.95,\"reason\":\"Invoice question.\"}");
		mockMvc.perform(post("/api/v1/chat")
						.header("Authorization", "Bearer " + averyJwt)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"message":"What is the amount due on my bill?"}
								"""))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.specialist").value("BILLING"));

		assertThat(capturedPrompt.get()).anySatisfy(message -> assertThat(message.getText())
				.contains("Your role in this conversation: billing specialist."));
	}

	@Test
	void humanRouteCreatesOneOpenEscalationAndAppendsTwoSessionMessages() throws Exception {
		routerResponse.set("{\"specialist\":\"HUMAN\",\"confidence\":0.95,\"reason\":\"Customer asked for a person.\"}");
		var conversationId = UUID.randomUUID().toString();
		int specialistCallsBefore = chatModelCalls.get();
		double escalationsBefore = meterRegistry.counter("support.escalations.opened").count();

		var first = humanChat(conversationId, "Please connect me to a person.");
		var escalationId = jsonMapper.readTree(first).path("pendingActions").get(0).path("escalationId").asString();
		String reference = escalationId.substring(0, 8).toUpperCase(java.util.Locale.ROOT);

		assertThat(first).contains("Your reference is " + reference + ".");
		assertThat(jsonMapper.readTree(first).path("pendingActions").get(0).path("type").asString())
				.isEqualTo("HUMAN_HANDOFF");
		assertThat(jsonMapper.readTree(first).path("pendingActions").get(0).path("reference").asString())
				.isEqualTo(reference);
		assertThat(count("select count(*) from escalations where status = 'OPEN'")).isEqualTo(1);
		assertThat(jdbcClient.sql("""
						select count(*) from ai_session_event
						where session_id = :sessionId and message_type in ('USER', 'ASSISTANT')
						""")
				.param("sessionId", conversationId)
				.query(Long.class)
				.single()).isEqualTo(2);
		assertThat(chatModelCalls.get()).isEqualTo(specialistCallsBefore);
		assertThat(meterRegistry.counter("support.escalations.opened").count()).isEqualTo(escalationsBefore + 1);

		var second = humanChat(conversationId, "Please connect me to a person.");
		assertThat(jsonMapper.readTree(second).path("pendingActions").get(0).path("escalationId").asString())
				.isEqualTo(escalationId);
		assertThat(count("select count(*) from escalations where status = 'OPEN'")).isEqualTo(1);
		assertThat(meterRegistry.counter("support.escalations.opened").count()).isEqualTo(escalationsBefore + 1);
	}

	@Test
	void requestHumanAgentToolCreatesAndDeduplicatesEscalations() {
		var identity = new CustomerIdentity("avery", "ACC-1001", UUID.randomUUID().toString());
		var firstActions = new PendingActions();
		var secondActions = new PendingActions();
		var first = supportTools.requestHumanAgent(
				"Customer asked for a person.",
				"Customer needs account help.",
				new ToolContext(Map.of(
						CustomerIdentity.KEY, identity,
						CacheabilityTracker.KEY, new CacheabilityTracker(),
						PendingActions.KEY, firstActions)));
		var second = supportTools.requestHumanAgent(
				"Customer asked for a person.",
				"Customer needs account help.",
				new ToolContext(Map.of(
						CustomerIdentity.KEY, identity,
						CacheabilityTracker.KEY, new CacheabilityTracker(),
						PendingActions.KEY, secondActions)));

		assertThat(first.found()).isTrue();
		assertThat(second.found()).isTrue();
		assertThat(first.data().escalationId()).isEqualTo(second.data().escalationId());
		assertThat(firstActions.all()).hasSize(1);
		assertThat(secondActions.all()).hasSize(1);
		assertThat(count("select count(*) from escalations where conversation_id = '"
				+ identity.conversationId() + "'")).isEqualTo(1);
	}

	@Test
	void concurrentEscalationRequestsForOneConversationReturnTheSameOpenRecord() throws Exception {
		var identity = new CustomerIdentity("avery", "ACC-1001", UUID.randomUUID().toString());
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var futures = java.util.stream.IntStream.range(0, 8)
					.mapToObj(index -> executor.submit(() ->
							escalationService.open(identity, "Customer requested a person.", "Help is needed.")))
					.toList();
			var escalations = new java.util.ArrayList<com.customersupport.agent.escalation.Escalation>();
			for (var future : futures) {
				escalations.add(future.get());
			}

			assertThat(escalations.stream().map(com.customersupport.agent.escalation.Escalation::escalationId).toList())
					.containsOnly(escalations.get(0).escalationId());
			assertThat(count("select count(*) from escalations where conversation_id = '"
					+ identity.conversationId() + "'")).isEqualTo(1);
		}
	}

	@Test
	void adminsCanListAndResolveEscalationsWhileCustomersCannot() throws Exception {
		routerResponse.set("{\"specialist\":\"HUMAN\",\"confidence\":0.95,\"reason\":\"Customer asked for a person.\"}");
		var conversationId = UUID.randomUUID().toString();
		var response = jsonMapper.readTree(humanChat(conversationId, "I need a support representative."));
		var escalationId = response.path("pendingActions").get(0).path("escalationId").asString();
		var adminJwt = JwtTestSupport.token(mockMvc, "admin", demoPassword);

		mockMvc.perform(get("/api/v1/admin/escalations")
						.header("Authorization", "Bearer " + adminJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].escalationId").value(escalationId))
				.andExpect(jsonPath("$[0].status").value("OPEN"));

		mockMvc.perform(get("/api/v1/admin/escalations")
						.header("Authorization", "Bearer " + averyJwt))
				.andExpect(status().isForbidden());

		mockMvc.perform(post("/api/v1/admin/escalations/{id}/resolve", escalationId)
						.header("Authorization", "Bearer " + adminJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("RESOLVED"))
				.andExpect(jsonPath("$.resolvedBy").value("admin"));

		mockMvc.perform(post("/api/v1/admin/escalations/{id}/resolve", escalationId)
						.header("Authorization", "Bearer " + adminJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("RESOLVED"));

		mockMvc.perform(get("/api/v1/admin/escalations")
						.queryParam("status", "RESOLVED")
						.header("Authorization", "Bearer " + adminJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].escalationId").value(escalationId))
				.andExpect(jsonPath("$[0].status").value("RESOLVED"));

		mockMvc.perform(post("/api/v1/admin/escalations/{id}/resolve", UUID.randomUUID())
						.header("Authorization", "Bearer " + adminJwt))
				.andExpect(status().isNotFound());
	}

	@Test
	void modelFailureReturnsDegradedAnswerWithoutPersistingTheTurnOrConsumingBudget() throws Exception {
		var conversationId = UUID.randomUUID().toString();
		var budgetKey = "budget:avery:" + LocalDate.now(ZoneOffset.UTC);
		redisTemplate.opsForValue().set(budgetKey, "100");
		chatModelFailing.set(true);

		try {
			mockMvc.perform(post("/api/v1/chat")
							.header("Authorization", "Bearer " + averyJwt)
							.contentType(MediaType.APPLICATION_JSON)
							.content("""
									{"conversationId":"%s","message":"A question during a model outage"}
									""".formatted(conversationId)))
					.andExpect(status().isOk())
					.andExpect(jsonPath("$.degraded").value(true))
					.andExpect(jsonPath("$.route").value("degraded"))
					.andExpect(jsonPath("$.pendingActions").isEmpty())
					.andExpect(jsonPath("$.tokenUsage.totalTokens").value(0))
					.andExpect(jsonPath("$.answer").value(
							"I'm having trouble reaching the assistant right now. Please try again in a minute; your conversation is saved."));

			assertThat(jdbcClient.sql("select count(*) from ai_session where id = :sessionId")
					.param("sessionId", conversationId)
					.query(Long.class)
					.single()).isZero();
			assertThat(jdbcClient.sql("select count(*) from ai_session_event where session_id = :sessionId")
					.param("sessionId", conversationId)
					.query(Long.class)
					.single()).isZero();
			assertThat(redisTemplate.opsForValue().get(budgetKey)).isEqualTo("100");
		}
		finally {
			chatModelFailing.set(false);
		}
	}

	@Test
	void streamEndpointEmitsTokenEventsAndFinalDoneEvent() throws Exception {
		var conversationId = UUID.randomUUID().toString();
		var asyncResult = mockMvc.perform(post("/api/v1/chat/stream")
						.header("Authorization", "Bearer " + averyJwt)
						.accept(MediaType.TEXT_EVENT_STREAM)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"Stream a response"}
								""".formatted(conversationId)))
				.andExpect(request().asyncStarted())
				.andReturn();

		var response = mockMvc.perform(asyncDispatch(asyncResult))
				.andExpect(status().isOk())
				.andReturn()
				.getResponse()
				.getContentAsString();

		assertThat(response).contains("event:token", "Stubbed ", "customer-support answer", "event:done");
		assertThat(response.indexOf("event:token")).isLessThan(response.indexOf("event:done"));
		assertThat(response).contains(conversationId, "\"pendingActions\":[]", "\"route\":\"primary\"");
		assertThat(response).contains("\"specialist\":\"GENERAL\"");
	}

	@Test
	void humanStreamEmitsOneTokenThenDoneWithoutCallingSpecialistModel() throws Exception {
		routerResponse.set("{\"specialist\":\"HUMAN\",\"confidence\":0.95,\"reason\":\"Customer asked for a person.\"}");
		var conversationId = UUID.randomUUID().toString();
		int specialistCallsBefore = chatModelCalls.get();
		var asyncResult = mockMvc.perform(post("/api/v1/chat/stream")
						.header("Authorization", "Bearer " + averyJwt)
						.accept(MediaType.TEXT_EVENT_STREAM)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"Please let me speak to a person."}
								""".formatted(conversationId)))
				.andExpect(request().asyncStarted())
				.andReturn();

		var response = mockMvc.perform(asyncDispatch(asyncResult))
				.andExpect(status().isOk())
				.andReturn()
				.getResponse()
				.getContentAsString();

		assertThat(response).contains("event:token", "passed this conversation", "event:done", "\"specialist\":\"HUMAN\"");
		assertThat(response.indexOf("event:token")).isLessThan(response.indexOf("event:done"));
		assertThat(response.split("event:token", -1)).hasSize(2);
		assertThat(chatModelCalls.get()).isEqualTo(specialistCallsBefore);
	}

	@Test
	void streamFailureEmitsSafeErrorEventAndCompletes() throws Exception {
		var conversationId = UUID.randomUUID().toString();
		chatModelFailing.set(true);

		try {
			var asyncResult = mockMvc.perform(post("/api/v1/chat/stream")
							.header("Authorization", "Bearer " + averyJwt)
							.accept(MediaType.TEXT_EVENT_STREAM)
							.contentType(MediaType.APPLICATION_JSON)
							.content("""
									{"conversationId":"%s","message":"Stream during a model outage"}
									""".formatted(conversationId)))
					.andExpect(request().asyncStarted())
					.andReturn();

			var response = mockMvc.perform(asyncDispatch(asyncResult))
					.andExpect(status().isOk())
					.andReturn()
					.getResponse()
					.getContentAsString();

			assertThat(response).contains("event:error", "could not complete your request");
			assertThat(response).doesNotContain("stub model", "IllegalStateException");
			assertThat(jdbcClient.sql("select count(*) from ai_session where id = :sessionId")
					.param("sessionId", conversationId)
					.query(Long.class)
					.single()).isZero();
		}
		finally {
			chatModelFailing.set(false);
		}
	}

	private long count(String sql) {
		return jdbcClient.sql(sql).query(Long.class).single();
	}

	private String humanChat(String conversationId, String message) throws Exception {
		return mockMvc.perform(post("/api/v1/chat")
						.header("Authorization", "Bearer " + averyJwt)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"%s"}
								""".formatted(conversationId, message)))
				.andExpect(status().isOk())
				.andReturn()
				.getResponse()
				.getContentAsString();
	}
}
