package com.customersupport.agent.security;

import com.customersupport.agent.config.SupportProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
public class RedisRateLimiter {

	private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);
	private static final long WARN_INTERVAL_MILLIS = 60_000;
	private static final DefaultRedisScript<Long> INCREMENT_WINDOW = new DefaultRedisScript<>("""
			local count = redis.call('INCR', KEYS[1])
			if count == 1 then
				redis.call('EXPIRE', KEYS[1], 120)
			end
			return count
			""", Long.class);

	private final StringRedisTemplate redisTemplate;
	private final int requestsPerMinute;
	private final MeterRegistry meterRegistry;
	private final Clock clock;
	private final AtomicLong lastWarningAt = new AtomicLong(Long.MIN_VALUE);

	@Autowired
	public RedisRateLimiter(
			StringRedisTemplate redisTemplate,
			SupportProperties properties,
			MeterRegistry meterRegistry,
			Clock clock) {
		this(redisTemplate, properties.rateLimit().requestsPerMinute(), meterRegistry, clock);
	}

	RedisRateLimiter(
			StringRedisTemplate redisTemplate,
			int requestsPerMinute,
			MeterRegistry meterRegistry,
			Clock clock) {
		this.redisTemplate = redisTemplate;
		this.requestsPerMinute = requestsPerMinute;
		this.meterRegistry = meterRegistry;
		this.clock = clock;
		meterRegistry.counter("support.ratelimit.rejected");
		meterRegistry.counter("support.ratelimit.redis.errors");
	}

	public boolean tryAcquire(String subject) {
		var currentMinute = Math.floorDiv(clock.instant().getEpochSecond(), 60);
		var key = "rl:" + subject + ":" + currentMinute;
		try {
			Long count = redisTemplate.execute(INCREMENT_WINDOW, List.of(key));
			if (count == null) {
				recordRedisError(new IllegalStateException("The Redis rate-limit script returned no result."));
				return true;
			}
			if (count > requestsPerMinute) {
				meterRegistry.counter("support.ratelimit.rejected").increment();
				return false;
			}
			return true;
		}
		catch (RuntimeException exception) {
			recordRedisError(exception);
			return true;
		}
	}

	private void recordRedisError(RuntimeException exception) {
		meterRegistry.counter("support.ratelimit.redis.errors").increment();
		long now = clock.millis();
		long last = lastWarningAt.get();
		if ((last == Long.MIN_VALUE || now - last >= WARN_INTERVAL_MILLIS)
				&& lastWarningAt.compareAndSet(last, now)) {
			log.warn("Redis rate limiting failed; allowing the request.", exception);
		}
	}
}
