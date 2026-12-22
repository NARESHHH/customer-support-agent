package com.customersupport.agent.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.customersupport.agent.StubAiTestConfiguration;
import java.time.ZoneOffset;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(properties = {
		"support.security.jwt.secret=test-integration-jwt-secret-replace-me-0123456789",
		"support.rate-limit.requests-per-minute=1000",
		"support.budget.daily-tokens=100",
		"support.kb.ingest-on-startup=false",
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
class TokenBudgetIntegrationTest {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("pgvector/pgvector:pg17");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Value("${support.demo.password}")
	private String demoPassword;

	private String token;

	@BeforeEach
	void setUp() throws Exception {
		redisTemplate.execute((RedisCallback<Void>) connection -> {
			connection.serverCommands().flushDb();
			return null;
		});
		token = JwtTestSupport.token(mockMvc, "avery", demoPassword);
	}

	@Test
	void overBudgetRequestReturnsRetryAfterAndProblemDetail() throws Exception {
		var date = LocalDate.now(ZoneOffset.UTC);
		redisTemplate.opsForValue().set("budget:avery:" + date, "100");

		mockMvc.perform(post("/api/v1/chat")
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"message":"Show my current invoice"}
								"""))
				.andExpect(status().isTooManyRequests())
				.andExpect(header().exists("Retry-After"))
				.andExpect(jsonPath("$.title").value("Daily usage limit reached"))
				.andExpect(jsonPath("$.status").value(429));
	}
}
