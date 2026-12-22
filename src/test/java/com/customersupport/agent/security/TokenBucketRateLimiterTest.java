package com.customersupport.agent.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class TokenBucketRateLimiterTest {

	@Test
	void enforcesCapacityPerApiKeyAndRefillsOverTime() {
		var clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
		var limiter = new TokenBucketRateLimiter(2, clock);

		assertThat(limiter.tryAcquire("first-key")).isTrue();
		assertThat(limiter.tryAcquire("first-key")).isTrue();
		assertThat(limiter.tryAcquire("first-key")).isFalse();
		assertThat(limiter.tryAcquire("second-key")).isTrue();

		clock.advanceMillis(30_000);
		assertThat(limiter.tryAcquire("first-key")).isTrue();
	}

	private static final class MutableClock extends Clock {

		private final AtomicReference<Instant> instant;

		private MutableClock(Instant instant) {
			this.instant = new AtomicReference<>(instant);
		}

		private void advanceMillis(long millis) {
			instant.updateAndGet(current -> current.plusMillis(millis));
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return instant.get();
		}
	}
}
