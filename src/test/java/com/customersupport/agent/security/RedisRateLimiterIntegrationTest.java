package com.customersupport.agent.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.customersupport.agent.MutableClock;
import com.customersupport.agent.StubAiTestConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(properties = {
		"support.security.jwt.secret=test-integration-jwt-secret-replace-me-0123456789",
		"support.rate-limit.requests-per-minute=3",
		"support.kb.ingest-on-startup=false",
		"spring.docker.compose.enabled=false",
		"spring.autoconfigure.exclude="
				+ "org.springframework.ai.model.ollama.autoconfigure.OllamaApiAutoConfiguration,"
				+ "org.springframework.ai.model.ollama.autoconfigure.OllamaChatAutoConfiguration,"
				+ "org.springframework.ai.model.ollama.autoconfigure.OllamaEmbeddingAutoConfiguration,"
				+ "org.springframework.ai.model.ollama.autoconfigure.OllamaDecisionAutoConfiguration"
})
@Testcontainers(disabledWithoutDocker = true)
@Import(StubAiTestConfiguration.class)
@ActiveProfiles("dev")
class RedisRateLimiterIntegrationTest {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("pgvector/pgvector:pg17");

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Autowired
	private MeterRegistry meterRegistry;

	private MutableClock clock;
	private RedisRateLimiter limiter;

	@BeforeEach
	void setUp() {
		redisTemplate.execute((RedisCallback<Void>) connection -> {
			connection.serverCommands().flushDb();
			return null;
		});
		clock = new MutableClock(Instant.parse("2025-01-01T12:00:00Z"));
		limiter = new RedisRateLimiter(redisTemplate, 3, meterRegistry, clock);
	}

	@Test
	void enforcesWindowLimitIndependentlyPerSubjectAndResetsOnNextMinute() {
		assertThat(limiter.tryAcquire("avery")).isTrue();
		assertThat(limiter.tryAcquire("avery")).isTrue();
		assertThat(limiter.tryAcquire("avery")).isTrue();
		assertThat(limiter.tryAcquire("avery")).isFalse();

		assertThat(limiter.tryAcquire("jordan")).isTrue();
		assertThat(meterRegistry.counter("support.ratelimit.rejected").count()).isEqualTo(1);

		clock.advance(Duration.ofMinutes(1));
		assertThat(limiter.tryAcquire("avery")).isTrue();
	}
}
