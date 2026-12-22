package com.customersupport.agent;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import reactor.core.publisher.Flux;

/**
 * Deterministic stand-ins for the chat and embedding models so integration tests never call Ollama.
 * Identical texts get identical one-hot embeddings (cosine similarity 1); different texts almost always differ.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(RedisTestContainerConfiguration.class)
public class StubAiTestConfiguration {

	public static final String STUB_ANSWER = "Stubbed customer-support answer";

	@Bean
	AtomicReference<List<Message>> capturedPrompt() {
		return new AtomicReference<>(List.of());
	}

	@Bean
	AtomicReference<List<Message>> capturedRouterPrompt() {
		return new AtomicReference<>(List.of());
	}

	@Bean
	AtomicReference<String> routerResponse() {
		return new AtomicReference<>(
				"{\"specialist\":\"GENERAL\",\"confidence\":0.9,\"reason\":\"General support request.\"}");
	}

	@Bean
	AtomicInteger chatModelCalls() {
		return new AtomicInteger();
	}

	@Bean
	AtomicInteger routerModelCalls() {
		return new AtomicInteger();
	}

	@Bean
	AtomicBoolean chatModelFailing() {
		return new AtomicBoolean();
	}

	@Bean
	ChatModel chatModel(
			AtomicReference<List<Message>> capturedPrompt,
			AtomicReference<List<Message>> capturedRouterPrompt,
			AtomicReference<String> routerResponse,
			AtomicInteger chatModelCalls,
			AtomicInteger routerModelCalls,
			AtomicBoolean chatModelFailing) {
		return new ChatModel() {
			@Override
			public ChatResponse call(Prompt prompt) {
				if (isRouterPrompt(prompt)) {
					routerModelCalls.incrementAndGet();
					capturedRouterPrompt.set(List.copyOf(prompt.getInstructions()));
					if (chatModelFailing.get()) {
						throw new IllegalStateException("The stub model is configured to fail.");
					}
					return routerChatResponse(routerResponse.get());
				}
				chatModelCalls.incrementAndGet();
				capturedPrompt.set(List.copyOf(prompt.getInstructions()));
				if (chatModelFailing.get()) {
					throw new IllegalStateException("The stub model is configured to fail.");
				}
				return new ChatResponse(List.of(new Generation(new AssistantMessage(STUB_ANSWER))));
			}

			@Override
			public Flux<ChatResponse> stream(Prompt prompt) {
				if (isRouterPrompt(prompt)) {
					routerModelCalls.incrementAndGet();
					capturedRouterPrompt.set(List.copyOf(prompt.getInstructions()));
					return Flux.just(new ChatResponse(
							List.of(new Generation(new AssistantMessage(routerResponse.get())))));
				}
				chatModelCalls.incrementAndGet();
				capturedPrompt.set(List.copyOf(prompt.getInstructions()));
				if (chatModelFailing.get()) {
					return Flux.error(new IllegalStateException("The stub model is configured to fail."));
				}
				return Flux.just(
						new ChatResponse(List.of(new Generation(new AssistantMessage("Stubbed ")))),
						new ChatResponse(List.of(new Generation(new AssistantMessage("customer-support answer")))));
			}

			private boolean isRouterPrompt(Prompt prompt) {
				return prompt.getInstructions().stream()
						.anyMatch(message -> message.getMessageType() == MessageType.SYSTEM
								&& message.getText().contains("You route messages for"));
			}
		};
	}

	private static ChatResponse routerChatResponse(String output) {
		return new ChatResponse(
				List.of(new Generation(new AssistantMessage(output))),
				ChatResponseMetadata.builder().usage(new DefaultUsage(5, 5, 10)).build());
	}

	@Bean
	EmbeddingModel embeddingModel() {
		return new EmbeddingModel() {
			@Override
			public EmbeddingResponse call(EmbeddingRequest request) {
				var inputs = request.getInstructions();
				var embeddings = IntStream.range(0, inputs.size())
						.mapToObj(index -> new Embedding(vectorFor(inputs.get(index)), index))
						.toList();
				return new EmbeddingResponse(embeddings);
			}

			@Override
			public float[] embed(Document document) {
				return vectorFor(document.getFormattedContent());
			}

			@Override
			public int dimensions() {
				return 768;
			}

			private float[] vectorFor(String content) {
				var vector = new float[768];
				var normalized = content.toLowerCase(Locale.ROOT);
				var topic = normalized.contains("refund") ? 0
						: normalized.contains("router") ? 1
						: normalized.contains("outage") ? 2
						: normalized.contains("upgrade") || normalized.contains("plan") ? 3
						: normalized.contains("billing") || normalized.contains("payment")
								|| normalized.contains("invoice") ? 4
						: 767;
				vector[topic] = 1.0f;
				return vector;
			}
		};
	}
}
