package com.customersupport.agent.agent;

import com.customersupport.agent.config.SupportProperties;
import com.customersupport.agent.memory.FailedTurnEventRepository;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

@Component
public class ResilientModelAdvisor implements CallAdvisor, StreamAdvisor {

	public static final String ROUTE_CONTEXT_KEY = "support.ai.route";

	private static final Logger log = LoggerFactory.getLogger(ResilientModelAdvisor.class);
	private static final int ORDER = 1101;

	private final ResilientModelExecutor modelExecutor;
	private final SupportProperties properties;
	private final FailedTurnEventRepository failedTurnEventRepository;

	public ResilientModelAdvisor(
			ResilientModelExecutor modelExecutor,
			SupportProperties properties,
			FailedTurnEventRepository failedTurnEventRepository) {
		this.modelExecutor = modelExecutor;
		this.properties = properties;
		this.failedTurnEventRepository = failedTurnEventRepository;
	}

	@Override
	public String getName() {
		return "resilientModelAdvisor";
	}

	@Override
	public int getOrder() {
		return ORDER;
	}

	@Override
	public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
		Supplier<ChatClientResponse> primary = () -> chain.copy(this).nextCall(request);
		var fallbackModel = properties.ai().fallbackModel();
		Supplier<ChatClientResponse> fallback = fallbackModel == null || fallbackModel.isBlank()
				? null
				: () -> chain.copy(this).nextCall(withModel(request, fallbackModel));

		try {
			var outcome = modelExecutor.execute(primary, fallback);
			return outcome.value().mutate().context(ROUTE_CONTEXT_KEY, outcome.route()).build();
		}
		catch (AiServiceUnavailableException exception) {
			removeFailedRequestEvent(request);
			throw exception;
		}
	}

	@Override
	public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
		return modelExecutor.executeStream(() -> chain.copy(this).nextStream(request).timeout(properties.ai().timeout()))
				.doOnError(exception -> removeFailedRequestEvent(request))
				.map(response -> response.mutate().context(ROUTE_CONTEXT_KEY, "primary").build());
	}

	private static ChatClientRequest withModel(ChatClientRequest request, String model) {
		var currentOptions = request.prompt().getOptions();
		var optionsBuilder = currentOptions == null ? ChatOptions.builder() : currentOptions.mutate();
		optionsBuilder.model(model);
		var prompt = request.prompt().mutate().chatOptions(optionsBuilder.build()).build();
		return request.mutate().prompt(prompt).build();
	}

	private void removeFailedRequestEvent(ChatClientRequest request) {
		var sessionId = request.context().get(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY);
		var eventId = request.context().get(SessionMemoryAdvisor.REQUEST_EVENT_ID_CONTEXT_KEY);
		if (sessionId instanceof String session && eventId instanceof String event) {
			try {
				failedTurnEventRepository.delete(session, event);
			}
			catch (RuntimeException exception) {
				log.warn("Could not remove a failed request event from the session.", exception);
			}
		}
	}
}
