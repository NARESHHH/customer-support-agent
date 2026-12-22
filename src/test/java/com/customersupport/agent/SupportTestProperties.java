package com.customersupport.agent;

import com.customersupport.agent.config.SupportProperties;
import java.time.Duration;

public final class SupportTestProperties {

	private SupportTestProperties() {
	}

	public static SupportProperties create(String fallbackModel) {
		return new SupportProperties(
				new SupportProperties.Memory(20, Duration.ofHours(1)),
				new SupportProperties.Rag(4, 0.65),
				new SupportProperties.KnowledgeBase("classpath:kb/", false),
				new SupportProperties.RateLimit(30),
				new SupportProperties.Security(
						new SupportProperties.Jwt("customer-support-agent", Duration.ofMinutes(15))),
				new SupportProperties.Input(4000),
				new SupportProperties.Ai(
						"ollama/test-chat",
						"ollama/test-embedding",
						fallbackModel,
						Duration.ofSeconds(5),
						8,
						new SupportProperties.CircuitBreaker(
								50,
								20,
								10,
								SupportProperties.CircuitBreakerWindow.COUNT_BASED,
								Duration.ofSeconds(30),
								3,
								Duration.ofSeconds(20),
								50)),
				new SupportProperties.Router("", Duration.ofSeconds(5), 0.5, 0.7),
				new SupportProperties.Cache(true, 0.92, Duration.ofHours(24), Duration.ofMinutes(10)),
				new SupportProperties.Tickets(Duration.ofMinutes(30)),
				new SupportProperties.Budget(200_000),
				new SupportProperties.Audit(Duration.ofDays(90)));
	}

	public static SupportProperties withEmbeddingModelId(SupportProperties source, String embeddingModelId) {
		var ai = source.ai();
		return new SupportProperties(
				source.memory(),
				source.rag(),
				source.kb(),
				source.rateLimit(),
				source.security(),
				source.input(),
				new SupportProperties.Ai(
						ai.chatModelId(),
						embeddingModelId,
						ai.fallbackModel(),
						ai.timeout(),
						ai.maxConcurrentRequests(),
						ai.circuitBreaker()),
				source.router(),
				source.cache(),
				source.tickets(),
				source.budget(),
				source.audit());
	}

	public static SupportProperties withRouter(SupportProperties source, SupportProperties.Router router) {
		return new SupportProperties(
				source.memory(),
				source.rag(),
				source.kb(),
				source.rateLimit(),
				source.security(),
				source.input(),
				source.ai(),
				router,
				source.cache(),
				source.tickets(),
				source.budget(),
				source.audit());
	}
}
