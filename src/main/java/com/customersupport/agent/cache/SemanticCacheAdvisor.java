package com.customersupport.agent.cache;

import com.customersupport.agent.config.SupportProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Demonstrates a semantic cache as a Spring AI advisor: semantically similar first-turn, non-personalized
 * questions are answered from pgvector without calling RAG or the chat model.
 * <p>
 * It runs after the chat memory advisor, so cached answers are still recorded in conversation history.
 */
@Component
public class SemanticCacheAdvisor implements CallAdvisor {

	public static final String CACHE_HIT = "support.cache.hit";

	private static final Logger log = LoggerFactory.getLogger(SemanticCacheAdvisor.class);
	private static final int ORDER = SessionMemoryAdvisor.DEFAULT_ORDER + 50;
	private static final String REDACTION_MARKER = "[REDACTED";

	private final EmbeddingModel embeddingModel;
	private final SemanticCacheRepository repository;
	private final SupportProperties properties;
	private final MeterRegistry meterRegistry;
	private final String cacheVersion;

	public SemanticCacheAdvisor(
			EmbeddingModel embeddingModel,
			SemanticCacheRepository repository,
			SupportProperties properties,
			MeterRegistry meterRegistry,
			@Value("${spring.ai.ollama.chat.model:unknown}") String chatModel) {
		this.embeddingModel = embeddingModel;
		this.repository = repository;
		this.properties = properties;
		this.meterRegistry = meterRegistry;
		this.cacheVersion = sha256(chatModel + "\n" + systemPrompt());
	}

	@Override
	public String getName() {
		return "supportSemanticCacheAdvisor";
	}

	@Override
	public int getOrder() {
		return ORDER;
	}

	@Override
	public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
		var question = latestUserText(request.prompt().getInstructions());
		if (!properties.cache().enabled() || question == null || question.isBlank()
				|| question.contains(REDACTION_MARKER) || !isFirstTurn(request.prompt().getInstructions())) {
			count("skipped");
			return chain.nextCall(request);
		}

		float[] embedding;
		try {
			embedding = embeddingModel.embed(question);
			var match = repository.findBestMatch(embedding, cacheVersion, Instant.now());
			if (match.isPresent() && match.get().similarity() >= properties.cache().similarityThreshold()) {
				count("hit");
				log.debug("Semantic cache hit (similarity {})", match.get().similarity());
				return cachedResponse(request, match.get().answer());
			}
		}
		catch (RuntimeException exception) {
			log.warn("Semantic cache lookup failed; answering without the cache.", exception);
			count("error");
			return chain.nextCall(request);
		}

		count("miss");
		var response = chain.nextCall(request);
		storeIfCacheable(request, question, embedding, response);
		return response;
	}

	private void storeIfCacheable(ChatClientRequest request, String question, float[] embedding,
			ChatClientResponse response) {
		if (!(request.context().get(CacheabilityTracker.KEY) instanceof CacheabilityTracker tracker)
				|| tracker.isPersonalized()) {
			return;
		}
		var answer = answerText(response);
		if (answer == null || answer.isBlank()) {
			return;
		}
		if (!(response.context().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS) instanceof List<?> documents)
				|| documents.isEmpty()) {
			count("ungrounded");
			return;
		}
		try {
			var now = Instant.now();
			repository.store(question, answer, embedding, cacheVersion, now, now.plus(properties.cache().ttl()));
		}
		catch (RuntimeException exception) {
			log.warn("Could not store the answer in the semantic cache.", exception);
			count("error");
		}
	}

	private static boolean isFirstTurn(List<Message> messages) {
		var userMessages = messages.stream().filter(message -> message.getMessageType() == MessageType.USER).count();
		var otherTurns = messages.stream()
				.filter(message -> message.getMessageType() == MessageType.ASSISTANT
						|| message.getMessageType() == MessageType.TOOL)
				.count();
		return userMessages == 1 && otherTurns == 0;
	}

	private static String latestUserText(List<Message> messages) {
		for (int index = messages.size() - 1; index >= 0; index--) {
			if (messages.get(index).getMessageType() == MessageType.USER) {
				return messages.get(index).getText();
			}
		}
		return null;
	}

	private static String answerText(ChatClientResponse response) {
		var chatResponse = response.chatResponse();
		return chatResponse == null || chatResponse.getResult() == null
				? null
				: chatResponse.getResult().getOutput().getText();
	}

	private static ChatClientResponse cachedResponse(ChatClientRequest request, String answer) {
		var context = new HashMap<>(request.context());
		context.put(CACHE_HIT, true);
		return ChatClientResponse.builder()
				.chatResponse(new ChatResponse(List.of(new Generation(new AssistantMessage(answer)))))
				.context(context)
				.build();
	}

	private void count(String result) {
		meterRegistry.counter("support.semantic.cache", "result", result).increment();
	}

	private static String systemPrompt() {
		try {
			return new ClassPathResource("prompts/system.st").getContentAsString(StandardCharsets.UTF_8);
		}
		catch (IOException exception) {
			throw new IllegalStateException("Could not read the system prompt.", exception);
		}
	}

	private static String sha256(String value) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
					.digest(value.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is not available.", exception);
		}
	}
}
