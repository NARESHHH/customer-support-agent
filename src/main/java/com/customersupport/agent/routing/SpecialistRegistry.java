package com.customersupport.agent.routing;

import com.customersupport.agent.agent.GuardrailAdvisor;
import com.customersupport.agent.agent.ResilientModelAdvisor;
import com.customersupport.agent.audit.AuditingToolCallback;
import com.customersupport.agent.audit.ToolAuditRepository;
import com.customersupport.agent.cache.SemanticCacheAdvisor;
import com.customersupport.agent.cache.SemanticCacheRepository;
import com.customersupport.agent.config.SupportProperties;
import com.customersupport.agent.tools.CustomerSupportTools;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.Ordered;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class SpecialistRegistry {

	private static final Map<Specialist, Set<String>> TOOL_NAMES = Map.of(
			Specialist.BILLING, Set.of("getAccount", "getBillingSummary", "draftSupportTicket", "requestHumanAgent"),
			Specialist.OUTAGE, Set.of("checkOutage", "getAccount", "draftSupportTicket", "requestHumanAgent"),
			Specialist.TECHNICAL, Set.of("checkOutage", "draftSupportTicket", "requestHumanAgent"),
			Specialist.GENERAL, Set.of("getAccount", "draftSupportTicket", "requestHumanAgent"));

	private final Map<Specialist, ChatClient> clients = new EnumMap<>(Specialist.class);
	private final Map<Specialist, String> systemPrompts = new EnumMap<>(Specialist.class);

	public SpecialistRegistry(
			ChatClient.Builder builder,
			SessionService sessionService,
			VectorStore vectorStore,
			GuardrailAdvisor guardrailAdvisor,
			ResilientModelAdvisor resilientModelAdvisor,
			CustomerSupportTools supportTools,
			SupportProperties properties,
			ToolAuditRepository toolAuditRepository,
			ObjectMapper objectMapper,
			EmbeddingModel embeddingModel,
			SemanticCacheRepository semanticCacheRepository,
			MeterRegistry meterRegistry) {
		var auditedCallbacks = new ArrayList<ToolCallback>();
		for (ToolCallback callback : ToolCallbacks.from(supportTools)) {
			auditedCallbacks.add(new AuditingToolCallback(callback, toolAuditRepository, objectMapper, meterRegistry));
		}
		Map<String, ToolCallback> callbacksByName = auditedCallbacks.stream()
				.collect(Collectors.toMap(callback -> callback.getToolDefinition().name(), callback -> callback));

		var ragAdvisor = QuestionAnswerAdvisor.builder(vectorStore)
				.searchRequest(SearchRequest.builder()
						.topK(properties.rag().topK())
						.similarityThreshold(properties.rag().similarityThreshold())
						.build())
				.order(1100)
				.build();
		var loggerAdvisor = SimpleLoggerAdvisor.builder()
				.requestToString(request -> "Support chat request")
				.responseToString(response -> "Support chat response")
				.order(Ordered.LOWEST_PRECEDENCE)
				.build();
		var sessionAdvisors = SessionAdvisors.builder(sessionService)
				.memory(memory -> memory.eventFilter(EventFilter.lastN(properties.memory().maxMessages())))
				.build();

		for (Specialist specialist : List.of(
				Specialist.BILLING, Specialist.OUTAGE, Specialist.TECHNICAL, Specialist.GENERAL)) {
			String prompt = loadSystemPrompt(specialist);
			this.systemPrompts.put(specialist, prompt);
			var cacheAdvisor = new SemanticCacheAdvisor(
					embeddingModel, semanticCacheRepository, properties, meterRegistry, specialist.name(), prompt);
			var advisors = new ArrayList<Advisor>();
			advisors.add(guardrailAdvisor);
			advisors.addAll(sessionAdvisors);
			advisors.add(cacheAdvisor);
			advisors.add(ragAdvisor);
			advisors.add(resilientModelAdvisor);
			advisors.add(loggerAdvisor);
			var callbacks = TOOL_NAMES.get(specialist).stream()
					.map(callbacksByName::get)
					.toList();
			if (callbacks.stream().anyMatch(Objects::isNull)) {
				throw new IllegalStateException("A specialist is configured with an unknown tool.");
			}
			this.clients.put(specialist, builder.clone()
					.defaultSystem(prompt)
					.defaultAdvisors(advisors)
					.defaultToolCallbacks(callbacks)
					.build());
		}
	}

	public ChatClient client(Specialist specialist) {
		ChatClient client = clients.get(specialist);
		if (client == null) {
			throw new IllegalArgumentException("No ChatClient is registered for specialist " + specialist + ".");
		}
		return client;
	}

	public Set<String> toolNames(Specialist specialist) {
		Set<String> names = TOOL_NAMES.get(specialist);
		if (names == null) {
			throw new IllegalArgumentException("No tools are registered for specialist " + specialist + ".");
		}
		return names;
	}

	public String systemPrompt(Specialist specialist) {
		String prompt = systemPrompts.get(specialist);
		if (prompt == null) {
			throw new IllegalArgumentException("No system prompt is registered for specialist " + specialist + ".");
		}
		return prompt;
	}

	private static String loadSystemPrompt(Specialist specialist) {
		String base = read("prompts/system.st");
		String specialistPrompt = read("prompts/specialists/" + specialist.name().toLowerCase(Locale.ROOT) + ".st");
		return base + "\n\n" + specialistPrompt;
	}

	private static String read(String path) {
		try {
			return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
		}
		catch (IOException exception) {
			throw new IllegalStateException("Could not read prompt resource " + path + ".", exception);
		}
	}
}
