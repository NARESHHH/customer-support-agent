package com.customersupport.agent.loadtest;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.springframework.ai.chat.messages.AssistantMessage;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.context.annotation.Primary;
import reactor.core.publisher.Flux;

@Configuration(proxyBeanMethods = false)
@Profile("loadtest")
public class LoadTestModelConfiguration {

	private static final String ROUTER_ANSWER =
			"{\"specialist\":\"GENERAL\",\"confidence\":0.95,\"reason\":\"Load-test general support route.\"}";
	private static final String CHAT_ANSWER =
			"Thanks for contacting customer support. I can help with your account, billing, service, or equipment.";

	@Bean
	@Primary
	ChatModel loadTestChatModel(
			@Value("${support.loadtest.model-latency-min:PT1.5S}") Duration minimumLatency,
			@Value("${support.loadtest.model-latency-max:PT4S}") Duration maximumLatency) {
		return new ChatModel() {
			@Override
			public ChatResponse call(Prompt prompt) {
				if (isRouterPrompt(prompt)) {
					sleep(Duration.ofMillis(50));
					return response(ROUTER_ANSWER, 24, 18);
				}
				sleep(randomLatency(minimumLatency, maximumLatency));
				return response(CHAT_ANSWER, 500, 120);
			}

			@Override
			public Flux<ChatResponse> stream(Prompt prompt) {
				return Flux.defer(() -> {
					if (isRouterPrompt(prompt)) {
						sleep(Duration.ofMillis(50));
						return Flux.just(response(ROUTER_ANSWER, 24, 18));
					}
					sleep(randomLatency(minimumLatency, maximumLatency));
					return Flux.just(response(CHAT_ANSWER, 500, 120));
				});
			}

			private boolean isRouterPrompt(Prompt prompt) {
				return prompt.getInstructions().stream()
						.anyMatch(message -> message.getMessageType() == MessageType.SYSTEM
								&& message.getText().contains("You route messages for"));
			}

			private ChatResponse response(String text, int promptTokens, int completionTokens) {
				return new ChatResponse(
						List.of(new Generation(new AssistantMessage(text))),
						ChatResponseMetadata.builder()
								.usage(new DefaultUsage(promptTokens, completionTokens, promptTokens + completionTokens))
								.build());
			}

			private Duration randomLatency(Duration minimum, Duration maximum) {
				long minNanos = minimum.toNanos();
				long maxNanos = maximum.toNanos();
				return Duration.ofNanos(maxNanos <= minNanos
						? minNanos
						: ThreadLocalRandom.current().nextLong(minNanos, maxNanos));
			}

			private void sleep(Duration duration) {
				try {
					TimeUnit.NANOSECONDS.sleep(duration.toNanos());
				}
				catch (InterruptedException exception) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException("The load-test model call was interrupted.", exception);
				}
			}
		};
	}

	@Bean
	@Primary
	EmbeddingModel loadTestEmbeddingModel() {
		return new EmbeddingModel() {
			@Override
			public EmbeddingResponse call(EmbeddingRequest request) {
				var embeddings = java.util.stream.IntStream.range(0, request.getInstructions().size())
						.mapToObj(index -> new Embedding(hashEmbedding(request.getInstructions().get(index)), index))
						.toList();
				return new EmbeddingResponse(embeddings);
			}

			@Override
			public float[] embed(Document document) {
				return hashEmbedding(document.getFormattedContent());
			}

			@Override
			public int dimensions() {
				return 768;
			}

			private float[] hashEmbedding(String content) {
				try {
					byte[] value = content.getBytes(StandardCharsets.UTF_8);
					var vector = new float[768];
					var digest = MessageDigest.getInstance("SHA-256");
					for (int block = 0; block < 24; block++) {
						digest.reset();
						digest.update(value);
						byte[] blockDigest = digest.digest(ByteBuffer.allocate(Integer.BYTES).putInt(block).array());
						for (int index = 0; index < blockDigest.length; index++) {
							vector[block * blockDigest.length + index] = blockDigest[index] / 128.0f;
						}
					}
					return vector;
				}
				catch (NoSuchAlgorithmException exception) {
					throw new IllegalStateException("SHA-256 is not available.", exception);
				}
			}
		};
	}
}
