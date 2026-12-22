package com.customersupport.agent.agent;

import com.customersupport.agent.api.ConversationNotFoundException;
import com.customersupport.agent.api.ConversationSummary;
import com.customersupport.agent.cache.CacheabilityTracker;
import com.customersupport.agent.cache.SemanticCacheAdvisor;
import com.customersupport.agent.config.SupportProperties;
import com.customersupport.agent.escalation.Escalation;
import com.customersupport.agent.escalation.EscalationService;
import com.customersupport.agent.routing.ConversationRouter;
import com.customersupport.agent.routing.RouteDecision;
import com.customersupport.agent.routing.Specialist;
import com.customersupport.agent.routing.SpecialistRegistry;
import com.customersupport.agent.security.TokenBudgetService;
import com.customersupport.agent.tools.CustomerIdentity;
import com.customersupport.agent.tools.PendingAction;
import com.customersupport.agent.tools.PendingActions;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.session.CreateSessionRequest;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

@Service
public class SupportAgentService {

	private static final Logger log = LoggerFactory.getLogger(SupportAgentService.class);
	private static final String DEGRADED_ANSWER =
			"I'm having trouble reaching the assistant right now. Please try again in a minute; your conversation is saved.";
	private static final String STREAM_ERROR =
			"The support assistant could not complete your request. Please try again in a minute.";
	private static final String HUMAN_HANDOFF_REPLY =
			"I've passed this conversation to a member of our support team. They'll pick it up here and can see everything we've discussed, so you won't need to repeat yourself. Your reference is {reference}.";

	private final SpecialistRegistry specialistRegistry;
	private final ConversationRouter conversationRouter;
	private final EscalationService escalationService;
	private final SessionService sessionService;
	private final SupportProperties properties;
	private final TokenBudgetService tokenBudgetService;
	private final MeterRegistry meterRegistry;
	private final Semaphore llmPermits;

	public SupportAgentService(
			SpecialistRegistry specialistRegistry,
			ConversationRouter conversationRouter,
			EscalationService escalationService,
			SessionService sessionService,
			SupportProperties properties,
			TokenBudgetService tokenBudgetService,
			MeterRegistry meterRegistry) {
		this.specialistRegistry = specialistRegistry;
		this.conversationRouter = conversationRouter;
		this.escalationService = escalationService;
		this.sessionService = sessionService;
		this.properties = properties;
		this.tokenBudgetService = tokenBudgetService;
		this.meterRegistry = meterRegistry;
		this.llmPermits = new Semaphore(properties.ai().maxConcurrentRequests(), true);
	}

	public ChatResult chat(CustomerIdentity identity, String message) {
		boolean sessionExisted = assertConversationOwner(identity);
		tokenBudgetService.check(identity.username());
		var conversationId = identity.conversationId();
		RouteDecision decision = conversationRouter.route(identity, message);
		if (decision.specialist() == Specialist.HUMAN) {
			return humanHandoff(identity, message, decision, sessionExisted);
		}
		tokenBudgetService.check(identity.username());
		acquirePermit();
		try {
			var tracker = new CacheabilityTracker();
			var pendingActions = new PendingActions();
			try {
				var clientResponse = specialistRegistry.client(decision.specialist()).prompt()
						.user(message)
						.toolContext(toolContext(identity, tracker, pendingActions))
						.advisors(advisors -> advisors
								.param(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, conversationId)
								.param(SessionMemoryAdvisor.SESSION_METADATA_CONTEXT_KEY, Map.of("owner", identity.username()))
								.param(CacheabilityTracker.KEY, tracker))
						.call()
						.chatClientResponse();
				return chatResult(clientResponse, identity, pendingActions, decision.specialist(), message);
			}
			catch (AiServiceUnavailableException exception) {
				if (!sessionExisted) {
					deleteFailedSession(conversationId);
				}
				recordRoute("degraded");
				return new ChatResult(
						DEGRADED_ANSWER,
						conversationId,
						new TokenUsage(0, 0, 0),
						false,
						true,
						"degraded",
						List.of(),
						decision.specialist());
			}
		}
		finally {
			llmPermits.release();
		}
	}

	public void deleteConversation(CustomerIdentity identity) {
		assertConversationOwner(identity);
		sessionService.delete(identity.conversationId());
	}

	public Flux<ServerSentEvent<?>> stream(CustomerIdentity identity, String message) {
		boolean sessionExisted = assertConversationOwner(identity);
		tokenBudgetService.check(identity.username());
		RouteDecision decision = conversationRouter.route(identity, message);
		if (decision.specialist() == Specialist.HUMAN) {
			var result = humanHandoff(identity, message, decision, sessionExisted);
			return Flux.just(
					ServerSentEvent.builder(result.answer()).event("token").build(),
					ServerSentEvent.builder(new StreamDone(
									result.conversationId(),
									result.pendingActions(),
									result.route(),
									result.specialist().name()))
							.event("done")
							.build());
		}
		tokenBudgetService.check(identity.username());
		var conversationId = identity.conversationId();
		var tracker = new CacheabilityTracker();
		var pendingActions = new PendingActions();
		return Flux.defer(() -> {
			acquirePermit();
			var outputCharacters = new LongAdder();
			var streamUsage = new AtomicReference<Usage>();
			try {
				return specialistRegistry.client(decision.specialist()).prompt()
						.user(message)
						.toolContext(toolContext(identity, tracker, pendingActions))
						.advisors(advisors -> advisors
								.param(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, conversationId)
								.param(SessionMemoryAdvisor.SESSION_METADATA_CONTEXT_KEY, Map.of("owner", identity.username()))
								.param(CacheabilityTracker.KEY, tracker))
						.stream()
						.chatClientResponse()
						.<ServerSentEvent<?>>handle((clientResponse, sink) -> {
							var chatResponse = clientResponse.chatResponse();
							if (chatResponse == null) {
								return;
							}
							updateUsage(chatResponse, streamUsage);
							var text = responseText(chatResponse);
							if (text != null && !text.isEmpty()) {
								outputCharacters.add(text.length());
								sink.next(ServerSentEvent.builder(text).event("token").build());
							}
						})
						.concatWith(Flux.defer(() -> {
							var usage = streamUsage.get();
							long total;
							if (usage == null) {
								int promptTokens = estimatedTokens(message.length());
								int completionTokens = estimatedTokens((int) outputCharacters.sum());
								recordTokenMetrics(decision.specialist(), promptTokens, completionTokens);
								total = (long) promptTokens + completionTokens;
							}
							else {
								int promptTokens = usage.getPromptTokens() == null
										? estimatedTokens(message.length())
										: usage.getPromptTokens();
								int completionTokens = usage.getCompletionTokens() == null
										? estimatedTokens((int) outputCharacters.sum())
										: usage.getCompletionTokens();
								recordTokenMetrics(decision.specialist(), promptTokens, completionTokens);
								total = usage.getTotalTokens() == null
										? (long) promptTokens + completionTokens
										: usage.getTotalTokens().longValue();
							}
							tokenBudgetService.record(identity.username(), total);
							recordRoute("primary");
							return Flux.just(ServerSentEvent.builder(
											new StreamDone(
													conversationId,
													pendingActions.all(),
													"primary",
													decision.specialist().name()))
									.event("done")
									.build());
						}))
						.doFinally(signal -> llmPermits.release());
			}
			catch (RuntimeException exception) {
				llmPermits.release();
				return Flux.error(exception);
			}
		}).onErrorResume(exception -> {
			if (!sessionExisted) {
				deleteFailedSession(conversationId);
			}
			recordRoute("degraded");
			return Flux.just(ServerSentEvent.builder(new StreamError(STREAM_ERROR))
					.event("error")
					.build());
		});
	}

	public List<ConversationSummary> conversations(String username) {
		return sessionService.findByMetadata("owner", username).stream()
				.map(session -> new ConversationSummary(session.id(), session.createdAt()))
				.toList();
	}

	private ChatResult chatResult(
			ChatClientResponse clientResponse,
			CustomerIdentity identity,
			PendingActions pendingActions,
			Specialist specialist,
			String message) {
		boolean cached = Boolean.TRUE.equals(clientResponse.context().get(SemanticCacheAdvisor.CACHE_HIT));
		var response = clientResponse.chatResponse();
		assert response != null;
		var answer = responseText(response);
		var usage = response.getMetadata() == null ? null : response.getMetadata().getUsage();
		var totalTokens = usage == null ? null : usage.getTotalTokens();
		var tokenUsage = cached ? new TokenUsage(0, 0, 0) : tokenUsage(usage);
		String route = cached ? "cache" : route(clientResponse);
		if (!cached) {
			int promptTokens = usage == null || usage.getPromptTokens() == null
					? estimatedTokens(message.length())
					: usage.getPromptTokens();
			int completionTokens = usage == null || usage.getCompletionTokens() == null
					? estimatedTokens(answer == null ? 0 : answer.length())
					: usage.getCompletionTokens();
			recordTokenMetrics(specialist, promptTokens, completionTokens);
			long accountedTokens = totalTokens == null
					? (long) promptTokens + completionTokens
					: totalTokens.longValue();
			tokenBudgetService.record(identity.username(), accountedTokens);
		}
		recordRoute(route);
		return new ChatResult(
				answer == null ? "" : answer,
				identity.conversationId(),
				tokenUsage,
				cached,
				false,
				route,
				pendingActions.all(),
				specialist);
	}

	private ChatResult humanHandoff(
			CustomerIdentity identity,
			String message,
			RouteDecision decision,
			boolean sessionExisted) {
		Escalation escalation = escalationService.open(identity, decision.reason(), message);
		String reference = escalation.escalationId().substring(0, 8).toUpperCase(Locale.ROOT);
		String answer = HUMAN_HANDOFF_REPLY.replace("{reference}", reference);
		appendHumanHandoffMessages(identity, message, answer, sessionExisted);
		recordRoute("primary");
		return new ChatResult(
				answer,
				identity.conversationId(),
				new TokenUsage(0, 0, 0),
				false,
				false,
				"primary",
				List.of(PendingAction.humanHandoff(escalation.escalationId(), reference)),
				Specialist.HUMAN);
	}

	private void appendHumanHandoffMessages(
			CustomerIdentity identity,
			String message,
			String answer,
			boolean sessionExisted) {
		if (!sessionExisted) {
			var session = sessionService.findOrCreate(CreateSessionRequest.builder()
					.id(identity.conversationId())
					.metadata(Map.of("owner", identity.username()))
					.build());
			if (!identity.username().equals(session.metadata().get("owner"))) {
				throw new ConversationNotFoundException();
			}
		}
		for (int attempt = 0; attempt < 5; attempt++) {
			long version = sessionService.getEventVersion(identity.conversationId());
			var events = List.of(
					SessionEvent.builder()
							.sessionId(identity.conversationId())
							.message(new UserMessage(message))
							.build(),
					SessionEvent.builder()
							.sessionId(identity.conversationId())
							.message(new AssistantMessage(answer))
							.build());
			if (sessionService.appendEvents(identity.conversationId(), events, version)) {
				return;
			}
		}
		throw new IllegalStateException("The human handoff could not be appended to the conversation.");
	}

	private String route(ChatClientResponse response) {
		var route = response.context().get(ResilientModelAdvisor.ROUTE_CONTEXT_KEY);
		return route instanceof String value ? value : "primary";
	}

	private static TokenUsage tokenUsage(Usage usage) {
		return usage == null
				? new TokenUsage(null, null, null)
				: new TokenUsage(usage.getPromptTokens(), usage.getCompletionTokens(), usage.getTotalTokens());
	}

	private static void updateUsage(ChatResponse response, AtomicReference<Usage> streamUsage) {
		if (response.getMetadata() == null) {
			return;
		}
		Usage usage = response.getMetadata().getUsage();
		if (usage != null) {
			streamUsage.set(usage);
		}
	}

	private void recordTokenMetrics(Specialist specialist, Integer promptTokens, Integer completionTokens) {
		if (promptTokens != null && promptTokens > 0) {
			meterRegistry.counter("support.ai.tokens", "type", "prompt", "specialist", specialist.name())
					.increment(promptTokens);
		}
		if (completionTokens != null && completionTokens > 0) {
			meterRegistry.counter("support.ai.tokens", "type", "completion", "specialist", specialist.name())
					.increment(completionTokens);
		}
	}

	private static int estimatedTokens(int characters) {
		return Math.max(1, characters / 4);
	}

	private static String responseText(ChatResponse response) {
		return response.getResult() == null ? null : response.getResult().getOutput().getText();
	}

	private void acquirePermit() {
		try {
			if (!llmPermits.tryAcquire(properties.ai().timeout().toMillis(), TimeUnit.MILLISECONDS)) {
				throw new AiServiceUnavailableException("The AI service is at capacity.");
			}
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new AiServiceUnavailableException("The AI request was interrupted.", exception);
		}
	}

	private boolean assertConversationOwner(CustomerIdentity identity) {
		var session = sessionService.findById(identity.conversationId());
		if (session != null && !identity.username().equals(session.metadata().get("owner"))) {
			throw new ConversationNotFoundException();
		}
		return session != null;
	}

	private void deleteFailedSession(String conversationId) {
		try {
			sessionService.delete(conversationId);
		}
		catch (RuntimeException exception) {
			log.warn("Could not remove a session after a failed assistant response.", exception);
		}
	}

	private void recordRoute(String route) {
		meterRegistry.counter("support.ai.route", "route", route).increment();
	}

	private Map<String, Object> toolContext(
			CustomerIdentity identity,
			CacheabilityTracker tracker,
			PendingActions pendingActions) {
		return Map.of(
				CacheabilityTracker.KEY, tracker,
				CustomerIdentity.KEY, identity,
				PendingActions.KEY, pendingActions);
	}

	private record StreamDone(
			String conversationId,
			List<PendingAction> pendingActions,
			String route,
			String specialist) {
	}

	private record StreamError(String message) {
	}

	public record ChatResult(
			String answer,
			String conversationId,
			TokenUsage tokenUsage,
			boolean cached,
			boolean degraded,
			String route,
			List<PendingAction> pendingActions,
			Specialist specialist) {
	}

	public record TokenUsage(Integer promptTokens, Integer completionTokens, Integer totalTokens) {
	}
}
