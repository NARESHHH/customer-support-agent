package com.customersupport.agent.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.customersupport.agent.StubAiTestConfiguration;
import com.customersupport.agent.rag.KnowledgeBaseIngestor;
import com.customersupport.agent.security.JwtTestSupport;
import com.pgvector.PGvector;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(
		properties = {
				"support.security.jwt.secret=${test.jwt-seed}",
				"test.jwt-seed=test-integration-jwt-secret-replace-me-0123456789",
				"support.rate-limit.requests-per-minute=1000",
				"support.kb.ingest-on-startup=false",
				"support.cache.enabled=true",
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
class SemanticCacheIntegrationTest {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("pgvector/pgvector:pg17");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private AtomicInteger chatModelCalls;

	@Autowired
	private AtomicReference<String> routerResponse;

	@Autowired
	private KnowledgeBaseIngestor ingestor;

	@Autowired
	private SemanticCacheRepository semanticCacheRepository;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Value("${support.demo.password}")
	private String demoPassword;

	private String averyJwt;
	private String adminJwt;

	@BeforeEach
	void resetDatabase() throws Exception {
		routerResponse.set("{\"specialist\":\"GENERAL\",\"confidence\":0.9,\"reason\":\"General support request.\"}");
		jdbcClient.sql("delete from semantic_cache").update();
		jdbcClient.sql("delete from vector_store").update();
		jdbcClient.sql("delete from kb_documents").update();
		ingestor.ingest();
		averyJwt = JwtTestSupport.token(mockMvc, "avery", demoPassword);
		adminJwt = JwtTestSupport.token(mockMvc, "admin", demoPassword);
	}

	@Test
	void cachedAnswerIsScopedToTheRoutedSpecialist() throws Exception {
		var firstConversation = UUID.randomUUID().toString();
		var secondConversation = UUID.randomUUID().toString();
		routerResponse.set("{\"specialist\":\"BILLING\",\"confidence\":0.95,\"reason\":\"Refund policy question.\"}");
		var callsBefore = chatModelCalls.get();

		ask(firstConversation, "What is your refund policy?")
				.andExpect(jsonPath("$.specialist").value("BILLING"))
				.andExpect(jsonPath("$.cached").value(false));

		routerResponse.set("{\"specialist\":\"GENERAL\",\"confidence\":0.95,\"reason\":\"General support question.\"}");
		ask(secondConversation, "What is your refund policy?")
				.andExpect(jsonPath("$.specialist").value("GENERAL"))
				.andExpect(jsonPath("$.cached").value(false));

		assertThat(chatModelCalls.get() - callsBefore).isEqualTo(2);
		assertThat(count("select count(*) from semantic_cache")).isEqualTo(2);
	}

	@Test
	void repeatedQuestionInANewConversationIsServedFromCacheAndStillRecordedInMemory() throws Exception {
		var callsBefore = chatModelCalls.get();
		var secondConversation = UUID.randomUUID().toString();

		ask(UUID.randomUUID().toString(), "What is your refund policy?").andExpect(jsonPath("$.cached").value(false));
		var budgetKey = "budget:avery:" + LocalDate.now(ZoneOffset.UTC);
		redisTemplate.opsForValue().set(budgetKey, "123");
		ask(secondConversation, "What is your refund policy?")
				.andExpect(jsonPath("$.cached").value(true))
				.andExpect(jsonPath("$.route").value("cache"))
				.andExpect(jsonPath("$.answer").value(StubAiTestConfiguration.STUB_ANSWER));

		assertThat(chatModelCalls.get() - callsBefore).isEqualTo(1);
		assertThat(redisTemplate.opsForValue().get(budgetKey)).isEqualTo("133");
		assertThat(jdbcClient.sql("""
						select count(*) from ai_session_event
						where session_id = :sessionId and message_type is not null
						""")
				.param("sessionId", secondConversation)
				.query(Long.class)
				.single()).isEqualTo(2);
		assertThat(count("select count(*) from semantic_cache")).isEqualTo(1);
	}

	@Test
	void followUpTurnsAreNeitherServedFromNorStoredInTheCache() throws Exception {
		ask(UUID.randomUUID().toString(), "How do I reboot my router?");
		var conversation = UUID.randomUUID().toString();
		ask(conversation, "Hello there");
		var callsBefore = chatModelCalls.get();

		ask(conversation, "How do I reboot my router?").andExpect(jsonPath("$.cached").value(false));

		assertThat(chatModelCalls.get() - callsBefore).isEqualTo(1);
		assertThat(count("select count(*) from semantic_cache")).isEqualTo(1);
	}

	@Test
	void expiredEntriesAreMisses() throws Exception {
		ask(UUID.randomUUID().toString(), "What is your refund policy?");
		jdbcClient.sql("update semantic_cache set expires_at = now() - interval '1 hour'").update();

		ask(UUID.randomUUID().toString(), "What is your refund policy?")
				.andExpect(jsonPath("$.cached").value(false));
	}

	@Test
	void firstTurnWithoutRetrievedDocumentsIsNotCached() throws Exception {
		jdbcClient.sql("delete from vector_store").update();

		ask(UUID.randomUUID().toString(), "What is the capital of France?")
				.andExpect(jsonPath("$.cached").value(false))
				.andExpect(jsonPath("$.answer").value(StubAiTestConfiguration.STUB_ANSWER));

		assertThat(count("select count(*) from semantic_cache")).isZero();
	}

	@Test
	void deleteExpiredRemovesRowsInBatchesAndKeepsLiveRows() {
		var now = Instant.now();
		for (int index = 0; index < 5; index++) {
			insertCacheEntry(now.minusSeconds(1));
		}
		for (int index = 0; index < 2; index++) {
			insertCacheEntry(now.plusSeconds(3600));
		}

		assertThat(semanticCacheRepository.deleteExpired(now, 2)).isEqualTo(5);
		assertThat(count("select count(*) from semantic_cache")).isEqualTo(2);
	}

	@Test
	void knowledgeBaseChangesInvalidateTheCache() throws Exception {
		ask(UUID.randomUUID().toString(), "What is your refund policy?");
		assertThat(count("select count(*) from semantic_cache")).isEqualTo(1);

		jdbcClient.sql("delete from kb_documents").update();
		assertThat(ingestor.ingest()).isPositive();

		assertThat(count("select count(*) from semantic_cache")).isZero();
	}

	@Test
	void adminEndpointClearsTheCache() throws Exception {
		ask(UUID.randomUUID().toString(), "How do I reboot my router?");

		mockMvc.perform(delete("/api/v1/admin/cache").header("Authorization", "Bearer " + adminJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.entriesDeleted").value(1));
		assertThat(count("select count(*) from semantic_cache")).isZero();
	}

	private ResultActions ask(String conversationId, String message) throws Exception {
		return mockMvc.perform(post("/api/v1/chat")
						.header("Authorization", "Bearer " + averyJwt)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"%s"}
								""".formatted(conversationId, message)))
				.andExpect(status().isOk());
	}

	private long count(String sql) {
		return jdbcClient.sql(sql).query(Long.class).single();
	}

	private void insertCacheEntry(Instant expiresAt) {
		var now = Instant.now();
		var vector = new float[768];
		vector[0] = 1.0f;
		jdbcClient.sql("""
						insert into semantic_cache (id, question, answer, embedding, cache_version, created_at, expires_at)
						values (:id, :question, :answer, :embedding, :cacheVersion, :createdAt, :expiresAt)
						""")
				.param("id", UUID.randomUUID())
				.param("question", "test question")
				.param("answer", "test answer")
				.param("embedding", new PGvector(vector))
				.param("cacheVersion", "test-version")
				.param("createdAt", Timestamp.from(now))
				.param("expiresAt", Timestamp.from(expiresAt))
				.update();
	}
}
