package com.customersupport.agent.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.customersupport.agent.StubAiTestConfiguration;
import com.customersupport.agent.security.JwtTestSupport;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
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

	@Value("${support.demo.password}")
	private String demoPassword;

	private String averyJwt;

	@BeforeEach
	void clearSessions() throws Exception {
		jdbcClient.sql("delete from ai_session").update();
		jdbcClient.sql("delete from tool_audit_log").update();
		jdbcClient.sql("delete from ticket_drafts").update();
		averyJwt = JwtTestSupport.token(mockMvc, "avery", demoPassword);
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
						.header("Authorization", "Bearer " + averyJwt))
				.andExpect(status().isNoContent());

		assertThat(sessionCount(sessionId)).isZero();
		assertThat(eventCount(sessionId)).isZero();

		mockMvc.perform(delete("/api/v1/chat/" + UUID.randomUUID())
						.header("Authorization", "Bearer " + averyJwt))
				.andExpect(status().isNoContent());

		mockMvc.perform(delete("/api/v1/chat/not-a-uuid")
						.header("Authorization", "Bearer " + averyJwt))
				.andExpect(status().isBadRequest());

		mockMvc.perform(delete("/api/v1/chat/" + UUID.randomUUID()))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void purgesOldAuditRowsAndStaleDrafts() {
		var now = Instant.now();
		var oldAudit = UUID.randomUUID().toString();
		var recentAudit = UUID.randomUUID().toString();
		insertAudit(oldAudit, now.minus(Duration.ofDays(91)));
		insertAudit(recentAudit, now.minus(Duration.ofDays(30)));

		var staleDraft = UUID.randomUUID().toString();
		var recentDraft = UUID.randomUUID().toString();
		var confirmedDraft = UUID.randomUUID().toString();
		insertDraft(staleDraft, "DRAFT", now.minus(Duration.ofDays(8)));
		insertDraft(recentDraft, "DRAFT", now.minus(Duration.ofDays(3)));
		insertDraft(confirmedDraft, "CONFIRMED", now.minus(Duration.ofDays(8)));

		dataRetentionJobs.purgeRetainedRecords();

		assertThat(countById("tool_audit_log", "tool_name", oldAudit)).isZero();
		assertThat(countById("tool_audit_log", "tool_name", recentAudit)).isEqualTo(1);
		assertThat(countById("ticket_drafts", "draft_id", staleDraft)).isZero();
		assertThat(countById("ticket_drafts", "draft_id", recentDraft)).isEqualTo(1);
		assertThat(countById("ticket_drafts", "draft_id", confirmedDraft)).isEqualTo(1);
	}

	private void chat(String sessionId) throws Exception {
		mockMvc.perform(post("/api/v1/chat")
						.header("Authorization", "Bearer " + averyJwt)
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

	private void insertAudit(String toolName, Instant occurredAt) {
		jdbcClient.sql("""
						insert into tool_audit_log (
							occurred_at, username, account_id, conversation_id, tool_name, arguments,
							success, result_message, duration_ms
						)
						values (:occurredAt, 'avery', 'ACC-1001', 'retention-test', :toolName,
							'{}', true, 'Recorded', 1)
						""")
				.param("occurredAt", Timestamp.from(occurredAt))
				.param("toolName", toolName)
				.update();
	}

	private void insertDraft(String draftId, String status, Instant expiresAt) {
		jdbcClient.sql("""
						insert into ticket_drafts (
							draft_id, account_id, username, conversation_id, category, description, status,
							ticket_id, created_at, expires_at
						)
						values (:draftId, 'ACC-1001', 'avery', 'retention-test', 'connectivity',
							'Retention test', :status, null, :createdAt, :expiresAt)
						""")
				.param("draftId", draftId)
				.param("status", status)
				.param("createdAt", Timestamp.from(Instant.now().minus(Duration.ofDays(10))))
				.param("expiresAt", Timestamp.from(expiresAt))
				.update();
	}

	private long countById(String table, String column, String id) {
		return jdbcClient.sql("select count(*) from " + table + " where " + column + " = :id")
				.param("id", id)
				.query(Long.class)
				.single();
	}
}
