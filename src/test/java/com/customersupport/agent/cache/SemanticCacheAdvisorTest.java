package com.customersupport.agent.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.customersupport.agent.config.SupportProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;

class SemanticCacheAdvisorTest {

	private static final float[] EMBEDDING = {0.1f, 0.2f};

	private final EmbeddingModel embeddingModel = mock(EmbeddingModel.class);
	private final SemanticCacheRepository repository = mock(SemanticCacheRepository.class);
	private final CallAdvisorChain chain = mock(CallAdvisorChain.class);
	private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
	private final SemanticCacheAdvisor advisor = new SemanticCacheAdvisor(
			embeddingModel, repository, properties(true), meterRegistry, "test-model");

	@BeforeEach
	void setUp() {
		when(embeddingModel.embed(anyString())).thenReturn(EMBEDDING);
		when(chain.nextCall(any())).thenReturn(response("Fresh answer"));
	}

	@Test
	void servesSimilarQuestionFromCacheWithoutCallingTheModel() {
		var id = UUID.randomUUID();
		when(repository.findBestMatch(eq(EMBEDDING), anyString(), any()))
				.thenReturn(Optional.of(new SemanticCacheRepository.CacheHit(id, "Cached answer", 0.97)));

		var result = advisor.adviseCall(firstTurn("What is your refund policy?", new CacheabilityTracker()), chain);

		assertThat(text(result)).isEqualTo("Cached answer");
		assertThat(result.context()).containsEntry(SemanticCacheAdvisor.CACHE_HIT, true);
		verify(chain, never()).nextCall(any());
		assertThat(counter("hit")).isEqualTo(1);
	}

	@Test
	void treatsMatchesBelowTheThresholdAsMissesAndStoresTheNewAnswer() {
		when(repository.findBestMatch(any(), anyString(), any()))
				.thenReturn(Optional.of(new SemanticCacheRepository.CacheHit(UUID.randomUUID(), "Other", 0.80)));

		var result = advisor.adviseCall(firstTurn("What is your refund policy?", new CacheabilityTracker()), chain);

		assertThat(text(result)).isEqualTo("Fresh answer");
		verify(repository).store(eq("What is your refund policy?"), eq("Fresh answer"), eq(EMBEDDING), anyString(),
				any(), any());
		assertThat(counter("miss")).isEqualTo(1);
	}

	@Test
	void neverStoresAnswersThatUsedCustomerTools() {
		var tracker = new CacheabilityTracker();
		when(repository.findBestMatch(any(), anyString(), any())).thenReturn(Optional.empty());
		when(chain.nextCall(any())).thenAnswer(invocation -> {
			tracker.markPersonalized();
			return response("Your balance is $54.99");
		});

		advisor.adviseCall(firstTurn("What is my balance on ACC-1002?", tracker), chain);

		verify(repository, never()).store(any(), any(), any(), any(), any(), any());
	}

	@Test
	void neverStoresWhenNoTrackerWasProvided() {
		when(repository.findBestMatch(any(), anyString(), any())).thenReturn(Optional.empty());

		advisor.adviseCall(firstTurn("What is your refund policy?", null), chain);

		verify(repository, never()).store(any(), any(), any(), any(), any(), any());
	}

	@Test
	void skipsFollowUpTurnsBecauseTheirMeaningDependsOnHistory() {
		var messages = List.<Message>of(
				new SystemMessage("system"),
				new UserMessage("What is your refund policy?"),
				new AssistantMessage("Refunds take 5-10 days."),
				new UserMessage("Does that apply to equipment?"));

		var result = advisor.adviseCall(request(messages, new CacheabilityTracker()), chain);

		assertThat(text(result)).isEqualTo("Fresh answer");
		verifyNoInteractions(embeddingModel, repository);
		assertThat(counter("skipped")).isEqualTo(1);
	}

	@Test
	void skipsInputThatContainedRedactedPersonalData() {
		advisor.adviseCall(firstTurn("My card [REDACTED CARD] was charged twice", new CacheabilityTracker()), chain);

		verifyNoInteractions(embeddingModel, repository);
	}

	@Test
	void skipsEverythingWhenDisabled() {
		var disabled = new SemanticCacheAdvisor(embeddingModel, repository, properties(false), meterRegistry, "m");

		disabled.adviseCall(firstTurn("What is your refund policy?", new CacheabilityTracker()), chain);

		verifyNoInteractions(embeddingModel, repository);
	}

	@Test
	void fallsBackToTheModelWhenTheCacheFails() {
		when(repository.findBestMatch(any(), anyString(), any())).thenThrow(new IllegalStateException("db down"));

		var result = advisor.adviseCall(firstTurn("What is your refund policy?", new CacheabilityTracker()), chain);

		assertThat(text(result)).isEqualTo("Fresh answer");
		assertThat(counter("error")).isEqualTo(1);
	}

	@Test
	void doesNotStoreAnswersWithoutRetrievedDocuments() {
		when(repository.findBestMatch(any(), anyString(), any())).thenReturn(Optional.empty());
		when(chain.nextCall(any())).thenReturn(responseWithoutContext("Fresh answer"));

		advisor.adviseCall(firstTurn("What is your refund policy?", new CacheabilityTracker()), chain);

		verify(repository, never()).store(any(), any(), any(), any(), any(), any());
		assertThat(counter("ungrounded")).isEqualTo(1);
	}

	@Test
	void doesNotStoreAnswersWhenRetrievalFoundNothing() {
		when(repository.findBestMatch(any(), anyString(), any())).thenReturn(Optional.empty());
		when(chain.nextCall(any())).thenReturn(responseWithDocuments("Fresh answer", List.of()));

		advisor.adviseCall(firstTurn("What is your refund policy?", new CacheabilityTracker()), chain);

		verify(repository, never()).store(any(), any(), any(), any(), any(), any());
		assertThat(counter("ungrounded")).isEqualTo(1);
	}

	private double counter(String result) {
		return meterRegistry.counter("support.semantic.cache", "result", result).count();
	}

	private static ChatClientRequest firstTurn(String text, CacheabilityTracker tracker) {
		return request(List.of(new SystemMessage("system"), new UserMessage(text)), tracker);
	}

	private static ChatClientRequest request(List<Message> messages, CacheabilityTracker tracker) {
		return ChatClientRequest.builder()
				.prompt(new Prompt(messages))
				.context(tracker == null ? Map.of() : Map.of(CacheabilityTracker.KEY, tracker))
				.build();
	}

	private static ChatClientResponse response(String text) {
		return responseWithDocuments(text, List.of(new Document("Verified refund policy.")));
	}

	private static ChatClientResponse responseWithoutContext(String text) {
		return ChatClientResponse.builder()
				.chatResponse(new ChatResponse(List.of(new Generation(new AssistantMessage(text)))))
				.build();
	}

	private static ChatClientResponse responseWithDocuments(String text, List<?> documents) {
		return ChatClientResponse.builder()
				.chatResponse(new ChatResponse(List.of(new Generation(new AssistantMessage(text)))))
				.context(Map.of(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS, documents))
				.build();
	}

	private static String text(ChatClientResponse response) {
		return response.chatResponse().getResult().getOutput().getText();
	}

	private static SupportProperties properties(boolean cacheEnabled) {
		return new SupportProperties(
				new SupportProperties.Memory(20, Duration.ofHours(1)),
				new SupportProperties.Rag(4, 0.65),
				new SupportProperties.KnowledgeBase("classpath:kb/", false),
				new SupportProperties.RateLimit(30),
				new SupportProperties.Security(List.of("key")),
				new SupportProperties.Input(4000),
				new SupportProperties.Ai(Duration.ofSeconds(30), 8),
				new SupportProperties.Cache(cacheEnabled, 0.92, Duration.ofHours(24), Duration.ofMinutes(10)));
	}
}
