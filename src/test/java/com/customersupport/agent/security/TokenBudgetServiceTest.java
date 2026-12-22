package com.customersupport.agent.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.customersupport.agent.MutableClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

class TokenBudgetServiceTest {

	@SuppressWarnings("unchecked")
	@Test
	void rejectsAtLimitAndCalculatesSecondsUntilUtcMidnight() {
		var redisTemplate = mock(StringRedisTemplate.class);
		var valueOperations = mock(ValueOperations.class);
		when(redisTemplate.opsForValue()).thenReturn(valueOperations);
		when(valueOperations.get("budget:avery:2025-01-01")).thenReturn("100");
		var meterRegistry = new SimpleMeterRegistry();
		var service = new TokenBudgetService(
				redisTemplate,
				100,
				meterRegistry,
				new MutableClock(Instant.parse("2025-01-01T23:59:30Z")));

		assertThatThrownBy(() -> service.check("avery"))
				.isInstanceOf(DailyTokenLimitExceededException.class)
				.satisfies(exception -> assertThat(((DailyTokenLimitExceededException) exception).retryAfterSeconds())
						.isEqualTo(30));
		assertThat(meterRegistry.counter("support.budget.rejected").count()).isEqualTo(1);
	}

	@SuppressWarnings("unchecked")
	@Test
	void failsOpenAndCountsRedisErrors() {
		var redisTemplate = mock(StringRedisTemplate.class);
		var valueOperations = mock(ValueOperations.class);
		when(redisTemplate.opsForValue()).thenReturn(valueOperations);
		when(valueOperations.get(any())).thenThrow(new IllegalStateException("Redis unavailable"));
		when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any()))
				.thenThrow(new IllegalStateException("Redis unavailable"));
		var meterRegistry = new SimpleMeterRegistry();
		var service = new TokenBudgetService(
				redisTemplate,
				100,
				meterRegistry,
				new MutableClock(Instant.parse("2025-01-01T12:00:00Z")));

		service.check("avery");
		service.record("avery", 10);

		assertThat(meterRegistry.counter("support.budget.redis.errors").count()).isEqualTo(2);
	}
}
