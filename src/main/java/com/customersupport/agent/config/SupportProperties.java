package com.customersupport.agent.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("support")
public record SupportProperties(
		@Valid @NotNull Memory memory,
		@Valid @NotNull Rag rag,
		@Valid @NotNull KnowledgeBase kb,
		@Valid @NotNull RateLimit rateLimit,
		@Valid @NotNull Security security,
		@Valid @NotNull Input input,
		@Valid @NotNull Ai ai,
		@Valid @NotNull Router router,
		@Valid @NotNull Cache cache,
		@Valid @NotNull Tickets tickets,
		@Valid @NotNull Budget budget,
		@Valid @NotNull Audit audit) {

	public record Memory(
			@Min(2) @Max(200) int maxMessages,
			@NotNull Duration cleanupInterval) {
	}

	public record Rag(
			@Min(1) @Max(50) int topK,
			@DecimalMin("0.0") @DecimalMax("1.0") double similarityThreshold) {
	}

	public record KnowledgeBase(@NotBlank String location, boolean ingestOnStartup) {
	}

	public record RateLimit(@Min(1) @Max(10000) int requestsPerMinute) {
	}

	public record Security(@Valid @NotNull Jwt jwt) {
	}

	public record Jwt(@NotBlank String issuer, @NotNull Duration ttl) {
		public Jwt {
			if (ttl == null || ttl.isZero() || ttl.isNegative()) {
				throw new IllegalArgumentException("support.security.jwt.ttl must be positive.");
			}
		}
	}

	public record Input(@Min(100) @Max(10000) int maxLength) {
	}

	public record Ai(
			@NotBlank String chatModelId,
			@NotBlank String embeddingModelId,
			String fallbackModel,
			@NotNull Duration timeout,
			@Min(1) @Max(100) int maxConcurrentRequests,
			@Valid @NotNull CircuitBreaker circuitBreaker) {
	}

	public record Router(
			String model,
			@NotNull Duration timeout,
			@DecimalMin("0.0") @DecimalMax("1.0") double minConfidence,
			@DecimalMin("0.0") @DecimalMax("1.0") double humanMinConfidence) {
		public Router {
			if (timeout == null || timeout.isZero() || timeout.isNegative()) {
				throw new IllegalArgumentException("support.router.timeout must be positive.");
			}
		}
	}

	public record CircuitBreaker(
			@DecimalMin("1.0") @DecimalMax("100.0") double failureRateThreshold,
			@Min(1) @Max(1000) int slidingWindowSize,
			@Min(1) @Max(1000) int minimumNumberOfCalls,
			@NotNull CircuitBreakerWindow slidingWindowType,
			@NotNull Duration waitDurationInOpenState,
			@Min(1) @Max(1000) int permittedNumberOfCallsInHalfOpenState,
			@NotNull Duration slowCallDurationThreshold,
			@DecimalMin("1.0") @DecimalMax("100.0") double slowCallRateThreshold) {
	}

	public enum CircuitBreakerWindow {
		COUNT_BASED,
		TIME_BASED
	}

	public record Cache(
			boolean enabled,
			@DecimalMin("0.5") @DecimalMax("1.0") double similarityThreshold,
			@NotNull Duration ttl,
			@NotNull Duration cleanupInterval) {
	}

	public record Tickets(@NotNull Duration draftTtl) {
		public Tickets {
			if (draftTtl == null || draftTtl.isZero() || draftTtl.isNegative()) {
				throw new IllegalArgumentException("support.tickets.draft-ttl must be positive.");
			}
		}
	}

	public record Budget(@Min(0) long dailyTokens) {
	}

	public record Audit(@NotNull Duration retention) {
		public Audit {
			if (retention == null || retention.isZero() || retention.isNegative()) {
				throw new IllegalArgumentException("support.audit.retention must be positive.");
			}
		}
	}
}
