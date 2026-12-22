package com.customersupport.agent.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.customersupport.agent.SupportTestProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ResilientModelExecutorTest {

	@Test
	void returnsPrimaryRouteWhenPrimarySucceeds() {
		try (var aiExecutor = Executors.newVirtualThreadPerTaskExecutor()) {
			var executor = new ResilientModelExecutor(
					SupportTestProperties.create(""), aiExecutor, new SimpleMeterRegistry());

			var outcome = executor.execute(() -> "primary answer", () -> "fallback answer");

			assertThat(outcome.value()).isEqualTo("primary answer");
			assertThat(outcome.route()).isEqualTo("primary");
		}
	}

	@Test
	void returnsFallbackRouteWhenPrimaryFails() {
		try (var aiExecutor = Executors.newVirtualThreadPerTaskExecutor()) {
			var executor = new ResilientModelExecutor(
					SupportTestProperties.create(""), aiExecutor, new SimpleMeterRegistry());

			var outcome = executor.execute(
					() -> {
						throw new IllegalStateException("primary unavailable");
					},
					() -> "fallback answer");

			assertThat(outcome.value()).isEqualTo("fallback answer");
			assertThat(outcome.route()).isEqualTo("fallback");
		}
	}

	@Test
	void openCircuitSkipsPrimaryAndUsesFallback() {
		try (var aiExecutor = Executors.newVirtualThreadPerTaskExecutor()) {
			var executor = new ResilientModelExecutor(
					SupportTestProperties.create(""), aiExecutor, new SimpleMeterRegistry());
			var primaryCalls = new AtomicInteger();

			for (int index = 0; index < 10; index++) {
				executor.execute(
						() -> {
							primaryCalls.incrementAndGet();
							throw new IllegalStateException("primary unavailable");
						},
						() -> "fallback answer");
			}

			assertThat(executor.circuitBreaker().getState().name()).isEqualTo("OPEN");
			var outcome = executor.execute(
					() -> {
						primaryCalls.incrementAndGet();
						return "unexpected";
					},
					() -> "fallback answer");

			assertThat(outcome.route()).isEqualTo("fallback");
			assertThat(primaryCalls).hasValue(10);
		}
	}

	@Test
	void throwsUnavailableWhenPrimaryFailsWithoutFallback() {
		try (var aiExecutor = Executors.newVirtualThreadPerTaskExecutor()) {
			var executor = new ResilientModelExecutor(
					SupportTestProperties.create(""), aiExecutor, new SimpleMeterRegistry());

			assertThatThrownBy(() -> executor.execute(
					() -> {
						throw new IllegalStateException("primary unavailable");
					},
					null))
					.isInstanceOf(AiServiceUnavailableException.class);
		}
	}
}
