package com.customersupport.agent;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Deterministic stand-ins for the chat and embedding models so integration tests never call Ollama.
 * Identical texts get identical one-hot embeddings (cosine similarity 1); different texts almost always differ.
 */
@TestConfiguration(proxyBeanMethods = false)
public class StubAiTestConfiguration {

	public static final String STUB_ANSWER = "Stubbed customer-support answer";

	@Bean
	AtomicReference<List<Message>> capturedPrompt() {
		return new AtomicReference<>(List.of());
	}

	@Bean
	AtomicInteger chatModelCalls() {
		return new AtomicInteger();
	}

	@Bean
	ChatModel chatModel(AtomicReference<List<Message>> capturedPrompt, AtomicInteger chatModelCalls) {
		return new ChatModel() {
			@Override
			public ChatResponse call(Prompt prompt) {
				chatModelCalls.incrementAndGet();
				capturedPrompt.set(List.copyOf(prompt.getInstructions()));
				return new ChatResponse(List.of(new Generation(new AssistantMessage(STUB_ANSWER))));
			}
		};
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
