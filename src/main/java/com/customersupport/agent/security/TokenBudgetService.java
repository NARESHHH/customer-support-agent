package com.customersupport.agent.security;

import com.customersupport.agent.config.SupportProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

@Service
public class TokenBudgetService {

	private static final Logger log = LoggerFactory.getLogger(TokenBudgetService.class);
	private static final int REDIS_TTL_SECONDS = 172_800;
	private static final DefaultRedisScript<Long> ADD_TOKENS = new DefaultRedisScript<>("""
			local total = redis.call('INCRBY', KEYS[1], ARGV[1])
			redis.call('EXPIRE', KEYS[1], ARGV[2])
			return total
			""", Long.class);

	private final StringRedisTemplate redisTemplate;
	private final long dailyTokenLimit;
	private final MeterRegistry meterRegistry;
	private final Clock clock;

	@Autowired
	public TokenBudgetService(
			StringRedisTemplate redisTemplate,
			SupportProperties properties,
			MeterRegistry meterRegistry,
			Clock clock) {
		this(redisTemplate, properties.budget().dailyTokens(), meterRegistry, clock);
	}

	TokenBudgetService(
			StringRedisTemplate redisTemplate,
			long dailyTokenLimit,
			MeterRegistry meterRegistry,
			Clock clock) {
		this.redisTemplate = redisTemplate;
		this.dailyTokenLimit = dailyTokenLimit;
		this.meterRegistry = meterRegistry;
		this.clock = clock;
		meterRegistry.counter("support.budget.rejected");
		meterRegistry.counter("support.budget.redis.errors");
	}

	public void check(String subject) {
		if (dailyTokenLimit == 0) {
			return;
		}
		try {
			String value = redisTemplate.opsForValue().get(key(subject));
			long used = value == null ? 0 : Long.parseLong(value);
			if (used >= dailyTokenLimit) {
				meterRegistry.counter("support.budget.rejected").increment();
				throw new DailyTokenLimitExceededException(retryAfterSeconds());
			}
		}
		catch (DailyTokenLimitExceededException exception) {
			throw exception;
		}
		catch (RuntimeException exception) {
			recordRedisError(exception);
		}
	}

	public void record(String subject, long totalTokens) {
		if (dailyTokenLimit == 0 || totalTokens <= 0) {
			return;
		}
		try {
			redisTemplate.execute(
					ADD_TOKENS,
					List.of(key(subject)),
					Long.toString(totalTokens),
					Integer.toString(REDIS_TTL_SECONDS));
		}
		catch (RuntimeException exception) {
			recordRedisError(exception);
		}
	}

	String key(String subject) {
		var utcDate = clock.instant().atZone(ZoneOffset.UTC).toLocalDate();
		return "budget:" + subject + ":" + utcDate;
	}

	private long retryAfterSeconds() {
		var now = clock.instant();
		var nextMidnight = now.atZone(ZoneOffset.UTC).toLocalDate().plusDays(1)
				.atStartOfDay(ZoneOffset.UTC).toInstant();
		return Math.max(1, Duration.between(now, nextMidnight).getSeconds());
	}

	private void recordRedisError(RuntimeException exception) {
		meterRegistry.counter("support.budget.redis.errors").increment();
		log.warn("Redis token-budget accounting failed; allowing the request.", exception);
	}
}
