package com.customersupport.agent.routing;

import com.customersupport.agent.config.SupportProperties;
import com.customersupport.agent.security.TokenBudgetService;
import com.customersupport.agent.tools.CustomerIdentity;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.EventType;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
public class ConversationRouter {

	private static final Logger log = LoggerFactory.getLogger(ConversationRouter.class);
	private static final int HISTORY_SIZE = 6;
	private static final int MESSAGE_LIMIT = 500;

	private final ChatClient chatClient;
	private final SessionService sessionService;
	private final SupportProperties properties;
	private final ExecutorService aiExecutor;
	private final TokenBudgetService tokenBudgetService;
	private final MeterRegistry meterRegistry;
	private final PromptTemplate promptTemplate;
	private final BeanOutputConverter<RouteDecision> outputConverter;

	public ConversationRouter(
			ChatClient.Builder builder,
			SessionService sessionService,
			SupportProperties properties,
			ExecutorService aiExecutor,
			TokenBudgetService tokenBudgetService,
			MeterRegistry meterRegistry) {
		this.chatClient = builder.clone().build();
		this.sessionService = sessionService;
		this.properties = properties;
		this.aiExecutor = aiExecutor;
		this.tokenBudgetService = tokenBudgetService;
		this.meterRegistry = meterRegistry;
		this.promptTemplate = new PromptTemplate(new ClassPathResource("prompts/router.st"));
		this.outputConverter = new BeanOutputConverter<>(RouteDecision.class);
		meterRegistry.timer("support.router.latency");
		for (Specialist specialist : Specialist.values()) {
			meterRegistry.counter("support.router.decision", "specialist", specialist.name());
		}
		meterRegistry.counter("support.router.fallback", "reason", "error");
		meterRegistry.counter("support.router.fallback", "reason", "low_confidence");
	}

	public RouteDecision route(CustomerIdentity identity, String message) {
		var sample = Timer.start(meterRegistry);
		RouteDecision decision;
		boolean routerFailed = false;
		try {
			var future = aiExecutor.submit(() -> callRouter(identity, message));
			try {
				decision = future.get(properties.router().timeout().toMillis(), TimeUnit.MILLISECONDS);
			}
			catch (TimeoutException exception) {
				future.cancel(true);
				decision = fallback("error", "Routing timed out.");
				routerFailed = true;
			}
			catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				future.cancel(true);
				decision = fallback("error", "Routing was interrupted.");
				routerFailed = true;
			}
			catch (ExecutionException exception) {
				log.debug("Conversation routing failed.", exception.getCause());
				decision = fallback("error", "Routing was unavailable.");
				routerFailed = true;
			}
			if (!routerFailed && (decision.confidence() < properties.router().minConfidence()
					|| (decision.specialist() == Specialist.HUMAN
							&& decision.confidence() < properties.router().humanMinConfidence()))) {
				decision = fallback("low_confidence", nonBlank(decision.reason(), "Routing confidence was too low."));
			}
		}
		catch (RuntimeException exception) {
			log.debug("Conversation routing failed.", exception);
			decision = fallback("error", "Routing was unavailable.");
			routerFailed = true;
		}
		finally {
			sample.stop(meterRegistry.timer("support.router.latency"));
		}
		meterRegistry.counter("support.router.decision", "specialist", decision.specialist().name()).increment();
		return decision;
	}

	private RouteDecision callRouter(CustomerIdentity identity, String message) {
		String renderedPrompt = promptTemplate.render(Map.of(
				"history", history(identity),
				"message", message));
		var systemPrompt = renderedPrompt + "\n\n" + outputConverter.getFormat();
		var options = ChatOptions.builder().temperature(0.0);
		if (properties.router().model() != null && !properties.router().model().isBlank()) {
			options.model(properties.router().model());
		}
		var response = chatClient.prompt()
				.system(systemPrompt)
				.options(options)
				.call()
				.chatClientResponse();
		var chatResponse = response.chatResponse();
		if (chatResponse == null || chatResponse.getResult() == null
				|| chatResponse.getResult().getOutput().getText() == null) {
			throw new IllegalStateException("The router returned no structured result.");
		}
		String json = chatResponse.getResult().getOutput().getText();
		recordUsage(identity.username(), chatResponse, json, systemPrompt);
		var decision = outputConverter.convert(json);
		if (decision == null || decision.specialist() == null || !Double.isFinite(decision.confidence())) {
			throw new IllegalStateException("The router returned an invalid decision.");
		}
		return decision;
	}

	private String history(CustomerIdentity identity) {
		if (sessionService.findById(identity.conversationId()) == null) {
			return "";
		}
		var filter = EventFilter.builder()
				.eventTypes(Set.of(EventType.MESSAGE))
				.messageTypes(Set.of(MessageType.USER, MessageType.ASSISTANT))
				.lastN(HISTORY_SIZE)
				.build();
		List<String> lines = sessionService.getEvents(identity.conversationId(), filter).stream()
				.filter(event -> event.hasMessage())
				.filter(event -> event.getMessageType() == MessageType.USER
						|| event.getMessageType() == MessageType.ASSISTANT)
				.map(event -> {
					String speaker = event.getMessageType() == MessageType.USER ? "Customer" : "Assistant";
					return speaker + ": " + truncate(event.getMessage().getText());
				})
				.toList();
		return String.join("\n", lines.size() <= HISTORY_SIZE
				? lines
				: lines.subList(lines.size() - HISTORY_SIZE, lines.size()));
	}

	private void recordUsage(String username, ChatResponse response, String output, String prompt) {
		var metadata = response.getMetadata();
		var usage = metadata == null ? null : metadata.getUsage();
		Integer totalTokens = usage == null ? null : usage.getTotalTokens();
		Integer promptTokens = usage == null ? null : usage.getPromptTokens();
		Integer completionTokens = usage == null ? null : usage.getCompletionTokens();
		if (promptTokens == null || completionTokens == null) {
			promptTokens = Math.max(1, prompt.length() / 4);
			completionTokens = Math.max(1, output.length() / 4);
		}
		meterRegistry.counter("support.ai.tokens", "type", "prompt", "specialist", "ROUTER")
				.increment(promptTokens);
		meterRegistry.counter("support.ai.tokens", "type", "completion", "specialist", "ROUTER")
				.increment(completionTokens);
		long accountedTokens = totalTokens == null || totalTokens <= 0
				? (long) promptTokens + completionTokens
				: totalTokens.longValue();
		tokenBudgetService.record(username, accountedTokens);
	}

	private RouteDecision fallback(String reason, String explanation) {
		meterRegistry.counter("support.router.fallback", "reason", reason).increment();
		return new RouteDecision(Specialist.GENERAL, 0.0, explanation);
	}

	private static String truncate(String value) {
		if (value == null) {
			return "";
		}
		String singleLine = value.replace('\r', ' ').replace('\n', ' ');
		return singleLine.length() <= MESSAGE_LIMIT ? singleLine : singleLine.substring(0, MESSAGE_LIMIT);
	}

	private static String nonBlank(String value, String fallback) {
		return value == null || value.isBlank() ? fallback : value;
	}
}
