package com.customersupport.agent.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.customersupport.agent.SupportTestProperties;
import com.customersupport.agent.config.SupportProperties;
import com.customersupport.agent.security.TokenBudgetService;
import com.customersupport.agent.tools.CustomerIdentity;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.SessionService;
import reactor.core.publisher.Flux;

class ConversationRouterTest {

	private static final CustomerIdentity IDENTITY = new CustomerIdentity("avery", "ACC-1001", "conversation-1");

	@Test
	void parsesStructuredDecisionAndCountsRouterUsage() {
		try (var fixture = fixture(
				"{\"specialist\":\"BILLING\",\"confidence\":0.91,\"reason\":\"Invoice question.\"}",
				Duration.ofSeconds(2),
				List.of())) {
			var result = fixture.router().route(IDENTITY, "Show my latest invoice.");

			assertThat(result.specialist()).isEqualTo(Specialist.BILLING);
			assertThat(result.confidence()).isEqualTo(0.91);
			assertThat(fixture.capturedPrompt().get().getOptions().getModel()).isEqualTo("router-model-test");
			assertThat(fixture.capturedPrompt().get().getOptions().getTemperature()).isEqualTo(0.0);
			verify(fixture.tokenBudgetService()).record(eq("avery"), anyLong());
			assertThat(fixture.meterRegistry().counter("support.router.decision", "specialist", "BILLING").count())
					.isEqualTo(1);
		}
	}

	@Test
	void malformedResultFallsBackToGeneralAndCountsError() {
		try (var fixture = fixture("not structured output", Duration.ofSeconds(2), List.of())) {
			var result = fixture.router().route(IDENTITY, "Hello");

			assertThat(result.specialist()).isEqualTo(Specialist.GENERAL);
			assertThat(fixture.meterRegistry().counter("support.router.fallback", "reason", "error").count())
					.isEqualTo(1);
		}
	}

	@Test
	void lowConfidenceFallsBackToGeneralAndCountsLowConfidence() {
		try (var fixture = fixture(
				"{\"specialist\":\"BILLING\",\"confidence\":0.3,\"reason\":\"Maybe a bill question.\"}",
				Duration.ofSeconds(2),
				List.of())) {
			assertThat(fixture.router().route(IDENTITY, "Could you help?").specialist()).isEqualTo(Specialist.GENERAL);
			assertThat(fixture.meterRegistry().counter("support.router.fallback", "reason", "low_confidence").count())
					.isEqualTo(1);
		}
	}

	@Test
	void humanRequiresTheHigherConfidenceThreshold() {
		try (var medium = fixture(
						"{\"specialist\":\"HUMAN\",\"confidence\":0.6,\"reason\":\"Customer asked for an agent.\"}",
						Duration.ofSeconds(2),
						List.of());
				var high = fixture(
						"{\"specialist\":\"HUMAN\",\"confidence\":0.9,\"reason\":\"Customer asked for an agent.\"}",
						Duration.ofSeconds(2),
						List.of())) {
			assertThat(medium.router().route(IDENTITY, "Please connect me to a person.").specialist())
					.isEqualTo(Specialist.GENERAL);
			assertThat(high.router().route(IDENTITY, "Please connect me to a person.").specialist())
					.isEqualTo(Specialist.HUMAN);
		}
	}

	@Test
	void slowModelFallsBackWithinConfiguredTimeout() {
		try (var fixture = fixture(
				"{\"specialist\":\"OUTAGE\",\"confidence\":0.9,\"reason\":\"No service.\"}",
				Duration.ofMillis(100),
				List.of(),
				2500)) {
			long started = System.nanoTime();

			var result = fixture.router().route(IDENTITY, "My internet is down.");

			long elapsedMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
			assertThat(result.specialist()).isEqualTo(Specialist.GENERAL);
			assertThat(elapsedMillis).isLessThan(1000);
			assertThat(fixture.meterRegistry().counter("support.router.fallback", "reason", "error").count())
					.isEqualTo(1);
		}
	}

	@Test
	void promptContainsOnlyTheSixMostRecentMessagesAndTruncatesEachToFiveHundredCharacters() {
		String longMessage = "x".repeat(501);
		var history = List.of(
				event(new UserMessage("oldest customer message")),
				event(new AssistantMessage("oldest assistant message")),
				event(new UserMessage(longMessage)),
				event(new AssistantMessage("assistant reply 3")),
				event(new UserMessage("customer message 4")),
				event(new AssistantMessage("assistant reply 4")),
				event(new UserMessage("customer message 5")),
				event(new AssistantMessage("assistant reply 5")));
		try (var fixture = fixture(
				"{\"specialist\":\"GENERAL\",\"confidence\":0.9,\"reason\":\"General question.\"}",
				Duration.ofSeconds(2),
				history)) {
			fixture.router().route(IDENTITY, "Latest message here.");
			String prompt = fixture.capturedPrompt().get().getInstructions().stream()
					.map(Message::getText)
					.reduce("", (first, second) -> first + "\n" + second);
			String conversation = prompt.substring(prompt.indexOf("Recent conversation"), prompt.indexOf("Latest customer message"));

			assertThat(conversation).contains("Customer: " + "x".repeat(500));
			assertThat(conversation).doesNotContain("x".repeat(501));
			assertThat(conversation).doesNotContain("oldest customer message", "oldest assistant message");
			assertThat(conversation.lines().filter(line -> line.startsWith("Customer: ")
					|| line.startsWith("Assistant: ")).count()).isEqualTo(6);
			assertThat(prompt).contains("Latest customer message:\nLatest message here.");
		}
	}

	private static Fixture fixture(String response, Duration timeout, List<SessionEvent> history) {
		return fixture(response, timeout, history, 0);
	}

	private static Fixture fixture(String response, Duration timeout, List<SessionEvent> history, long delayMillis) {
		var capturedPrompt = new AtomicReference<Prompt>();
		var sessionService = mock(SessionService.class);
		when(sessionService.findById(IDENTITY.conversationId()))
				.thenReturn(Session.builder().id(IDENTITY.conversationId()).metadata(Map.of("owner", "avery")).build());
		when(sessionService.getEvents(eq(IDENTITY.conversationId()), any(EventFilter.class))).thenReturn(history);
		var tokenBudgetService = mock(TokenBudgetService.class);
		var meterRegistry = new SimpleMeterRegistry();
		var properties = SupportTestProperties.withRouter(
				SupportTestProperties.create(""), new SupportProperties.Router("router-model-test", timeout, 0.5, 0.7));
		var executor = Executors.newVirtualThreadPerTaskExecutor();
		ChatModel chatModel = new ChatModel() {
			@Override
			public ChatResponse call(Prompt prompt) {
				capturedPrompt.set(prompt);
				if (delayMillis > 0) {
					try {
						Thread.sleep(delayMillis);
					}
					catch (InterruptedException exception) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException(exception);
					}
				}
				return new ChatResponse(List.of(new Generation(new AssistantMessage(response))));
			}

			@Override
			public Flux<ChatResponse> stream(Prompt prompt) {
				return Flux.error(new UnsupportedOperationException());
			}
		};
		return new Fixture(
				new ConversationRouter(
						ChatClient.builder(chatModel),
						sessionService,
						properties,
						executor,
						tokenBudgetService,
						meterRegistry),
				capturedPrompt,
				tokenBudgetService,
				meterRegistry,
				executor);
	}

	private static SessionEvent event(Message message) {
		return SessionEvent.builder().sessionId(IDENTITY.conversationId()).message(message).build();
	}

	private record Fixture(
			ConversationRouter router,
			AtomicReference<Prompt> capturedPrompt,
			TokenBudgetService tokenBudgetService,
			SimpleMeterRegistry meterRegistry,
			ExecutorService executor) implements AutoCloseable {

		@Override
		public void close() {
			executor.close();
		}
	}
}
