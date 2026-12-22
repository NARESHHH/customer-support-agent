package com.customersupport.agent.agent;

import com.customersupport.agent.config.SupportProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

@Component
public class ResilientModelExecutor {

	private final CircuitBreaker circuitBreaker;
	private final ExecutorService aiExecutor;
	private final Duration timeout;

	public ResilientModelExecutor(
			SupportProperties properties,
			ExecutorService aiExecutor,
			MeterRegistry meterRegistry) {
		this.aiExecutor = aiExecutor;
		this.timeout = properties.ai().timeout();
		var settings = properties.ai().circuitBreaker();
		var circuitBreakerConfig = CircuitBreakerConfig.custom()
				.failureRateThreshold((float) settings.failureRateThreshold())
				.slidingWindowSize(settings.slidingWindowSize())
				.minimumNumberOfCalls(settings.minimumNumberOfCalls())
				.slidingWindowType(settings.slidingWindowType()
						== SupportProperties.CircuitBreakerWindow.COUNT_BASED
						? CircuitBreakerConfig.SlidingWindowType.COUNT_BASED
						: CircuitBreakerConfig.SlidingWindowType.TIME_BASED)
				.waitDurationInOpenState(settings.waitDurationInOpenState())
				.permittedNumberOfCallsInHalfOpenState(settings.permittedNumberOfCallsInHalfOpenState())
				.slowCallDurationThreshold(settings.slowCallDurationThreshold())
				.slowCallRateThreshold((float) settings.slowCallRateThreshold())
				.build();
		this.circuitBreaker = CircuitBreaker.of("primary-model", circuitBreakerConfig);
		Gauge.builder("support.ai.circuit.state", circuitBreaker, ResilientModelExecutor::stateValue)
				.register(meterRegistry);
	}

	public <T> ModelOutcome<T> execute(Supplier<T> primary, @Nullable Supplier<T> fallback) {
		try {
			return new ModelOutcome<>(circuitBreaker.executeSupplier(() -> executeWithTimeout(primary)), "primary");
		}
		catch (RuntimeException primaryFailure) {
			if (fallback == null) {
				throw new AiServiceUnavailableException("The AI provider could not complete the request.", primaryFailure);
			}
			try {
				return new ModelOutcome<>(executeWithTimeout(fallback), "fallback");
			}
			catch (RuntimeException fallbackFailure) {
				var unavailable =
						new AiServiceUnavailableException("The AI provider could not complete the request.", fallbackFailure);
				unavailable.addSuppressed(primaryFailure);
				throw unavailable;
			}
		}
	}

	public <T> Flux<T> executeStream(Supplier<Flux<T>> primary) {
		return Flux.defer(() -> {
			if (!circuitBreaker.tryAcquirePermission()) {
				return Flux.error(new AiServiceUnavailableException("The primary model circuit is open."));
			}
			long startedAt = System.nanoTime();
			var terminal = new AtomicBoolean();
			try {
				return primary.get()
						.doOnComplete(() -> {
							if (terminal.compareAndSet(false, true)) {
								circuitBreaker.onSuccess(System.nanoTime() - startedAt, TimeUnit.NANOSECONDS);
							}
						})
						.doOnError(exception -> {
							if (terminal.compareAndSet(false, true)) {
								circuitBreaker.onError(
										System.nanoTime() - startedAt, TimeUnit.NANOSECONDS, exception);
							}
						})
						.doOnCancel(() -> {
							if (terminal.compareAndSet(false, true)) {
								circuitBreaker.releasePermission();
							}
						});
			}
			catch (RuntimeException exception) {
				if (terminal.compareAndSet(false, true)) {
					circuitBreaker.onError(System.nanoTime() - startedAt, TimeUnit.NANOSECONDS, exception);
				}
				return Flux.error(exception);
			}
		});
	}

	CircuitBreaker circuitBreaker() {
		return circuitBreaker;
	}

	private <T> T executeWithTimeout(Supplier<T> supplier) {
		var future = aiExecutor.submit(supplier::get);
		try {
			return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (TimeoutException exception) {
			future.cancel(true);
			throw new AiServiceUnavailableException("The AI provider did not respond in time.", exception);
		}
		catch (InterruptedException exception) {
			future.cancel(true);
			Thread.currentThread().interrupt();
			throw new AiServiceUnavailableException("The AI request was interrupted.", exception);
		}
		catch (ExecutionException exception) {
			var cause = exception.getCause();
			if (cause instanceof RuntimeException runtimeException) {
				throw runtimeException;
			}
			if (cause instanceof Error error) {
				throw error;
			}
			throw new AiServiceUnavailableException("The AI provider could not complete the request.", cause);
		}
	}

	private static double stateValue(CircuitBreaker circuitBreaker) {
		return switch (circuitBreaker.getState()) {
			case CLOSED -> 0;
			case OPEN -> 1;
			case HALF_OPEN -> 2;
			default -> -1;
		};
	}
}
