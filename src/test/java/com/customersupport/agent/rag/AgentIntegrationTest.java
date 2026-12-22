package com.customersupport.agent.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.customersupport.agent.StubAiTestConfiguration;
import com.customersupport.agent.support.AccountRepository;
import com.customersupport.agent.support.TicketRepository;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.Message;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;

@SpringBootTest(
		properties = {
				"support.security.api-keys[0]=integration-key",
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

	@Autowired
	private AtomicReference<List<Message>> capturedPrompt;

	@Test
	void flywaySeedsSupportRepositoriesAndTickets() {
		assertThat(accountRepository.findById("ACC-1001")).isPresent();
		assertThat(accountRepository.findById("UNKNOWN")).isEmpty();

		var ticket = ticketRepository.create("ACC-1001", "connectivity", "Intermittent service");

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
	void chatEndpointUsesPersistentConversationHistoryWithStubModels() throws Exception {
		mockMvc.perform(post("/api/v1/chat")
						.header("X-API-Key", "integration-key")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"My first message"}
								""".formatted(CONVERSATION_ID)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.answer").value(StubAiTestConfiguration.STUB_ANSWER))
				.andExpect(jsonPath("$.conversationId").value(CONVERSATION_ID));

		mockMvc.perform(post("/api/v1/chat")
						.header("X-API-Key", "integration-key")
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

	private long count(String sql) {
		return jdbcClient.sql(sql).query(Long.class).single();
	}
}
