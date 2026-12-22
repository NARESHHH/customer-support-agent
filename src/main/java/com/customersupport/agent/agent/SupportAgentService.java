package com.customersupport.agent.agent;

import com.customersupport.agent.cache.CacheabilityTracker;
import com.customersupport.agent.cache.SemanticCacheAdvisor;
import com.customersupport.agent.config.SupportProperties;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

@Service
public class SupportAgentService {

	private final ChatClient chatClient;
	private final SessionService sessionService;
	private final SupportProperties properties;
	private final ExecutorService aiExecutor;
	private final Semaphore llmPermits;

	public SupportAgentService(
			ChatClient supportChatClient,
			SessionService sessionService,
			SupportProperties properties,
			ExecutorService aiExecutor) {
		this.chatClient = supportChatClient;
		this.sessionService = sessionService;
		this.properties = properties;
		this.aiExecutor = aiExecutor;
		this.llmPermits = new Semaphore(properties.ai().maxConcurrentRequests(), true);
	}

	public ChatResult chat(String conversationId, String message) {
		try {
			if (!llmPermits.tryAcquire(properties.ai().timeout().toMillis(), TimeUnit.MILLISECONDS)) {
				throw new AiServiceUnavailableException("The AI service is at capacity.");
			}
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new AiServiceUnavailableException("The AI request was interrupted.", exception);
		}
		try {
			var tracker = new CacheabilityTracker();
			var future = aiExecutor.submit(() -> chatClient.prompt()
					.user(message)
					.toolContext(Map.of(CacheabilityTracker.KEY, tracker))
					.advisors(advisors -> advisors
							.param(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, conversationId)
							.param(CacheabilityTracker.KEY, tracker))
					.call()
					.chatClientResponse());
			try {
				var clientResponse = future.get(properties.ai().timeout().toMillis(), TimeUnit.MILLISECONDS);
				var cached = Boolean.TRUE.equals(clientResponse.context().get(SemanticCacheAdvisor.CACHE_HIT));
				var response = clientResponse.chatResponse();
                assert response != null;
                var answer = response.getResult() == null ? "" : response.getResult().getOutput().getText();
				var usage = response.getMetadata().getUsage();
				return new ChatResult(answer, conversationId, new TokenUsage(
                        usage.getPromptTokens(),
                        usage.getCompletionTokens(),
                        usage.getTotalTokens()), cached);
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
			catch (Exception exception) {
				throw new AiServiceUnavailableException("The AI provider could not complete the request.", exception);
			}
		}
		finally {
			llmPermits.release();
		}
	}

	public void deleteConversation(String conversationId) {
		sessionService.delete(conversationId);
	}

	public Flux<String> stream(String conversationId, String message) {
		return Flux.defer(() -> {
			try {
				if (!llmPermits.tryAcquire(properties.ai().timeout().toMillis(), TimeUnit.MILLISECONDS)) {
					return Flux.error(new AiServiceUnavailableException("The AI service is at capacity."));
				}
			}
			catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				return Flux.error(new AiServiceUnavailableException("The AI request was interrupted.", exception));
			}
			return chatClient.prompt()
					.user(message)
					.advisors(advisors -> advisors
							.param(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, conversationId))
					.stream()
					.content()
					.timeout(properties.ai().timeout())
					.onErrorMap(TimeoutException.class,
							exception -> new AiServiceUnavailableException("The AI provider did not respond in time.", exception))
					.doFinally(signal -> llmPermits.release());
		});
	}

	public record ChatResult(String answer, String conversationId, TokenUsage tokenUsage, boolean cached) {
	}

	public record TokenUsage(Integer promptTokens, Integer completionTokens, Integer totalTokens) {
	}
}
