package com.customersupport.agent.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.customersupport.agent.agent.SupportAgentService;
import com.customersupport.agent.agent.SupportAgentService.ChatResult;
import com.customersupport.agent.agent.SupportAgentService.TokenUsage;
import com.customersupport.agent.security.ApiSecurityConfiguration;
import com.customersupport.agent.security.TokenBucketRateLimiter;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = ChatController.class)
@Import({
		ApiSecurityConfiguration.class,
		TokenBucketRateLimiter.class,
		GlobalExceptionHandler.class
})
@org.springframework.test.context.TestPropertySource(properties = {
		"support.security.api-keys[0]=test-key",
		"support.rate-limit.requests-per-minute=6"
})
class ChatControllerTest {

	private static final String CONVERSATION_ID = "c2f9a866-e333-49ba-b870-166b89b10f64";

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private SupportAgentService supportAgentService;

	@Test
	void securesValidatesAndRateLimitsChatRequests() throws Exception {
		when(supportAgentService.chat(any(), any())).thenAnswer(invocation -> {
			var conversationId = invocation.<String>getArgument(0);
			return new ChatResult(
					conversationId.equals(CONVERSATION_ID) ? "Your invoice is ready." : "Hello from the support agent.",
					conversationId,
					conversationId.equals(CONVERSATION_ID)
							? new TokenUsage(8, 6, 14)
							: new TokenUsage(null, null, null),
					false);
		});
		when(supportAgentService.stream(any(), any())).thenReturn(Flux.just("stream response"));

		mockMvc.perform(post("/api/v1/chat")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"Show my current invoice"}
								""".formatted(CONVERSATION_ID)))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.status").value(401));

		mockMvc.perform(post("/api/v1/chat")
						.header("X-API-Key", "wrong-key")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"message":"Show my current invoice"}
								"""))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.status").value(403));

		mockMvc.perform(post("/api/v1/chat")
						.header("X-API-Key", "test-key")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"Show my current invoice"}
								""".formatted(CONVERSATION_ID)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.answer").value("Your invoice is ready."))
				.andExpect(jsonPath("$.conversationId").value(CONVERSATION_ID))
				.andExpect(jsonPath("$.tokenUsage.totalTokens").value(14));

		mockMvc.perform(post("/api/v1/chat")
						.header("X-API-Key", "test-key")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"message":"   "}
								"""))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.status").value(400))
				.andExpect(jsonPath("$.title").value("Invalid request"));

		mockMvc.perform(post("/api/v1/chat")
						.header("X-API-Key", "test-key")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"message":"Hello"}
								"""))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.conversationId").isNotEmpty());

		var streamResult = mockMvc.perform(post("/api/v1/chat/stream")
						.header("X-API-Key", "test-key")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"message":"Stream a response"}
								"""))
				.andExpect(request().asyncStarted())
				.andReturn();

		mockMvc.perform(asyncDispatch(streamResult))
				.andExpect(status().isOk())
				.andExpect(content().string(Matchers.containsString("stream response")));

		mockMvc.perform(delete("/api/v1/chat/" + CONVERSATION_ID)
						.header("X-API-Key", "test-key"))
				.andExpect(status().isNoContent());

		verify(supportAgentService).deleteConversation(CONVERSATION_ID);

		mockMvc.perform(delete("/api/v1/chat/not-a-uuid")
						.header("X-API-Key", "test-key"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.status").value(400));

		mockMvc.perform(delete("/api/v1/chat/" + CONVERSATION_ID))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.status").value(401));

		mockMvc.perform(post("/api/v1/chat")
						.header("X-API-Key", "test-key")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"message":"One request too many"}
								"""))
				.andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.status").value(429))
				.andExpect(jsonPath("$.title").value("Rate limit exceeded"));
	}
}
