package com.customersupport.agent.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.customersupport.agent.StubAiTestConfiguration;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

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
class SessionRetentionIntegrationTest {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("pgvector/pgvector:pg17");

	@Autowired
	private DataRetentionJobs dataRetentionJobs;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private MockMvc mockMvc;

	@BeforeEach
	void clearSessions() {
		jdbcClient.sql("delete from ai_session").update();
	}

	@Test
	void purgeExpiredSessionsDeletesExpiredSessionAndEventsOnly() throws Exception {
		var expiredSession = UUID.randomUUID().toString();
		var liveSession = UUID.randomUUID().toString();
		chat(expiredSession);
		chat(liveSession);

		assertThat(sessionCount(expiredSession)).isEqualTo(1);
		assertThat(eventCount(expiredSession)).isPositive();
		assertThat(sessionCount(liveSession)).isEqualTo(1);
		assertThat(eventCount(liveSession)).isPositive();

		jdbcClient.sql("update ai_session set expires_at = :expiresAt where id = :id")
				.param("expiresAt", Timestamp.from(Instant.now().minusSeconds(1)))
				.param("id", expiredSession)
				.update();

		dataRetentionJobs.purgeExpiredSessions();

		assertThat(sessionCount(expiredSession)).isZero();
		assertThat(eventCount(expiredSession)).isZero();
		assertThat(sessionCount(liveSession)).isEqualTo(1);
		assertThat(eventCount(liveSession)).isPositive();
	}

	@Test
	void deleteEndpointRemovesExistingSessionAndIsIdempotent() throws Exception {
		var sessionId = UUID.randomUUID().toString();
		chat(sessionId);

		mockMvc.perform(delete("/api/v1/chat/" + sessionId)
						.header("X-API-Key", "integration-key"))
				.andExpect(status().isNoContent());

		assertThat(sessionCount(sessionId)).isZero();
		assertThat(eventCount(sessionId)).isZero();

		mockMvc.perform(delete("/api/v1/chat/" + UUID.randomUUID())
						.header("X-API-Key", "integration-key"))
				.andExpect(status().isNoContent());

		mockMvc.perform(delete("/api/v1/chat/not-a-uuid")
						.header("X-API-Key", "integration-key"))
				.andExpect(status().isBadRequest());

		mockMvc.perform(delete("/api/v1/chat/" + UUID.randomUUID()))
				.andExpect(status().isUnauthorized());
	}

	private void chat(String sessionId) throws Exception {
		mockMvc.perform(post("/api/v1/chat")
						.header("X-API-Key", "integration-key")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"Hello"}
								""".formatted(sessionId)))
				.andExpect(status().isOk());
	}

	private long sessionCount(String sessionId) {
		return jdbcClient.sql("select count(*) from ai_session where id = :id")
				.param("id", sessionId)
				.query(Long.class)
				.single();
	}

	private long eventCount(String sessionId) {
		return jdbcClient.sql("select count(*) from ai_session_event where session_id = :sessionId")
				.param("sessionId", sessionId)
				.query(Long.class)
				.single();
	}
}
