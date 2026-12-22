package com.customersupport.agent.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.customersupport.agent.SupportTestProperties;
import com.customersupport.agent.memory.FailedTurnEventRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;

class FallbackModelOptionsTest {

	@Test
	void fallbackModelOverridePreservesTemperatureAndToolCallbacks() {
		try (var aiExecutor = Executors.newVirtualThreadPerTaskExecutor()) {
			var properties = SupportTestProperties.create("fallback-model");
			var modelCalls = new AtomicInteger();
			var prompts = new CopyOnWriteArrayList<Prompt>();
			var callback = ToolCallbacks.from(new ExampleTools())[0];
			ChatOptions modelOptions = GoogleGenAiChatOptions.builder()
					.temperature(0.2)
					.toolCallbacks(callback)
					.build();
			ChatModel chatModel = new ChatModel() {
				@Override
				public ChatOptions getOptions() {
					return modelOptions;
				}

				@Override
				public ChatResponse call(Prompt prompt) {
					prompts.add(prompt);
					if (modelCalls.getAndIncrement() == 0) {
						throw new IllegalStateException("primary unavailable");
					}
					return new ChatResponse(List.of(new Generation(new AssistantMessage("fallback answer"))));
				}
			};
			var executor = new ResilientModelExecutor(properties, aiExecutor, new SimpleMeterRegistry());
			var advisor = new ResilientModelAdvisor(
					executor, properties, mock(FailedTurnEventRepository.class));
			var chatClient = ChatClient.builder(chatModel)
					.defaultToolCallbacks(callback)
					.defaultAdvisors(advisor)
					.build();

			var response = chatClient.prompt()
					.user("hello")
					.options(GoogleGenAiChatOptions.builder().temperature(0.2).toolCallbacks(callback))
					.call()
					.chatClientResponse();
			var fallbackOptions = prompts.get(1).getOptions();

			assertThat(response.context()).containsEntry(ResilientModelAdvisor.ROUTE_CONTEXT_KEY, "fallback");
			assertThat(fallbackOptions.getModel()).isEqualTo("fallback-model");
			assertThat(fallbackOptions.getTemperature()).isEqualTo(0.2);
			assertThat(fallbackOptions).isInstanceOf(GoogleGenAiChatOptions.class);
			assertThat(((GoogleGenAiChatOptions) fallbackOptions).getToolCallbacks()).contains(callback);
		}
	}

	static class ExampleTools {

		@Tool(description = "A test-only operation.")
		public String sample() {
			return "sample";
		}
	}
}
