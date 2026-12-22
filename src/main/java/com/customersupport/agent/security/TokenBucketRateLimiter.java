package com.customersupport.agent.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class TokenBucketRateLimiter {

	private final int requestsPerMinute;
	private final Clock clock;
	private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

	@Autowired
	public TokenBucketRateLimiter(com.customersupport.agent.config.SupportProperties properties) {
		this(properties.rateLimit().requestsPerMinute(), Clock.systemUTC());
	}

	TokenBucketRateLimiter(int requestsPerMinute, Clock clock) {
		this.requestsPerMinute = requestsPerMinute;
		this.clock = clock;
	}

	public boolean tryAcquire(String apiKey) {
		return buckets.computeIfAbsent(hash(apiKey), ignored -> new Bucket(requestsPerMinute, clock.millis()))
				.tryAcquire(requestsPerMinute, clock.millis());
	}

	private String hash(String apiKey) {
		try {
			return java.util.HexFormat.of().formatHex(
					MessageDigest.getInstance("SHA-256").digest(apiKey.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is not available.", exception);
		}
	}

	private static final class Bucket {

		private double tokens;
		private long lastRefillMillis;

		private Bucket(int capacity, long nowMillis) {
			this.tokens = capacity;
			this.lastRefillMillis = nowMillis;
		}

		private synchronized boolean tryAcquire(int capacity, long nowMillis) {
			var elapsedMillis = Math.max(0L, nowMillis - lastRefillMillis);
			tokens = Math.min(capacity, tokens + elapsedMillis * capacity / 60_000.0);
			lastRefillMillis = nowMillis;
			if (tokens < 1.0) {
				return false;
			}
			tokens -= 1.0;
			return true;
		}
	}
}
