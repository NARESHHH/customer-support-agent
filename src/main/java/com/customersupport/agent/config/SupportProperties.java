package com.customersupport.agent.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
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
		@Valid @NotNull Cache cache) {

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

	public record Security(List<String> apiKeys) {
		public Security {
			apiKeys = apiKeys == null ? List.of() : List.copyOf(apiKeys);
		}
	}

	public record Input(@Min(100) @Max(10000) int maxLength) {
	}

	public record Ai(@NotNull Duration timeout, @Min(1) @Max(100) int maxConcurrentRequests) {
	}

	public record Cache(
			boolean enabled,
			@DecimalMin("0.5") @DecimalMax("1.0") double similarityThreshold,
			@NotNull Duration ttl,
			@NotNull Duration cleanupInterval) {
	}
}
