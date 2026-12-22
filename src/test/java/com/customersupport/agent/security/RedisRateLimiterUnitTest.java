package com.customersupport.agent.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.customersupport.agent.MutableClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

class RedisRateLimiterUnitTest {

	@Test
	void allowsRequestsAndCountsRedisFailuresAsFailOpen() {
		var redisTemplate = mock(StringRedisTemplate.class);
		var meterRegistry = new SimpleMeterRegistry();
		when(redisTemplate.execute(any(RedisScript.class), anyList()))
				.thenThrow(new IllegalStateException("Redis unavailable"));
		var limiter = new RedisRateLimiter(
				redisTemplate,
				3,
				meterRegistry,
				new MutableClock(Instant.parse("2025-01-01T12:00:00Z")));

		assertThat(limiter.tryAcquire("avery")).isTrue();
		assertThat(limiter.tryAcquire("avery")).isTrue();
		assertThat(meterRegistry.counter("support.ratelimit.redis.errors").count()).isEqualTo(2);
	}
}
