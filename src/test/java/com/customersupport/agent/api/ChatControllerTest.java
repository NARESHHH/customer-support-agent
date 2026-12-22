package com.customersupport.agent.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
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
import com.customersupport.agent.security.JwtConfiguration;
import com.customersupport.agent.security.RedisRateLimiter;
import com.customersupport.agent.tools.CustomerIdentity;
import com.customersupport.agent.routing.Specialist;
import java.util.List;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import reactor.core.publisher.Flux;

@WebMvcTest(controllers = ChatController.class)
@Import({
		ApiSecurityConfiguration.class,
		JwtConfiguration.class,
		GlobalExceptionHandler.class
})
@org.springframework.test.context.TestPropertySource(properties = {
		"support.security.jwt.secret=${test.jwt-seed}",
		"test.jwt-seed=test-only-jwt-secret-replace-me-0123456789",
		"support.rate-limit.requests-per-minute=6"
})
class ChatControllerTest {

	private static final String CONVERSATION_ID = "c2f9a866-e333-49ba-b870-166b89b10f64";

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private SupportAgentService supportAgentService;

	@MockitoBean
	private RedisRateLimiter redisRateLimiter;

	@Test
	void securesValidatesAndRateLimitsChatRequests() throws Exception {
		when(redisRateLimiter.tryAcquire(anyString())).thenReturn(true);
		when(supportAgentService.chat(any(CustomerIdentity.class), anyString())).thenAnswer(invocation -> {
			var identity = invocation.<CustomerIdentity>getArgument(0);
			var conversationId = identity.conversationId();
			return new ChatResult(
					conversationId.equals(CONVERSATION_ID) ? "Your invoice is ready." : "Hello from the support agent.",
					conversationId,
					conversationId.equals(CONVERSATION_ID)
							? new TokenUsage(8, 6, 14)
							: new TokenUsage(null, null, null),
					false,
					false,
					"primary",
					List.of(),
					Specialist.GENERAL);
		});
		when(supportAgentService.stream(any(CustomerIdentity.class), anyString()))
				.thenReturn(Flux.just(ServerSentEvent.builder("stream response").event("token").build()));

		mockMvc.perform(post("/api/v1/chat")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"Show my current invoice"}
								""".formatted(CONVERSATION_ID)))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.status").value(401));

		mockMvc.perform(post("/api/v1/chat")
						.header("Authorization", "Bearer not.a.jwt")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"message":"Show my current invoice"}
								"""))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.status").value(401));

		mockMvc.perform(post("/api/v1/chat")
						.with(customerJwt())
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"Show my current invoice"}
								""".formatted(CONVERSATION_ID)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.answer").value("Your invoice is ready."))
				.andExpect(jsonPath("$.conversationId").value(CONVERSATION_ID))
				.andExpect(jsonPath("$.tokenUsage.totalTokens").value(14))
				.andExpect(jsonPath("$.degraded").value(false))
				.andExpect(jsonPath("$.route").value("primary"))
				.andExpect(jsonPath("$.specialist").value("GENERAL"));

		mockMvc.perform(post("/api/v1/chat")
						.with(customerJwt())
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"message":"   "}
								"""))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.status").value(400))
				.andExpect(jsonPath("$.title").value("Invalid request"));

		mockMvc.perform(post("/api/v1/chat")
						.with(customerJwt())
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"message":"Hello"}
								"""))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.conversationId").isNotEmpty());

		var streamResult = mockMvc.perform(post("/api/v1/chat/stream")
						.with(customerJwt())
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
						.with(customerJwt()))
				.andExpect(status().isNoContent());

		verify(supportAgentService).deleteConversation(
				new CustomerIdentity("avery", "ACC-1001", CONVERSATION_ID));

		mockMvc.perform(delete("/api/v1/chat/not-a-uuid")
						.with(customerJwt()))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.status").value(400));

		mockMvc.perform(delete("/api/v1/chat/" + CONVERSATION_ID))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.status").value(401));

		when(redisRateLimiter.tryAcquire("avery")).thenReturn(false);
		mockMvc.perform(post("/api/v1/chat")
						.with(customerJwt())
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"message":"One request too many"}
								"""))
				.andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.status").value(429))
				.andExpect(jsonPath("$.title").value("Rate limit exceeded"));
	}

	private JwtRequestPostProcessor customerJwt() {
		return jwt()
				.jwt(jwt -> jwt.subject("avery").claim("account_id", "ACC-1001").claim("roles", List.of("CUSTOMER")))
				.authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
	}
}
