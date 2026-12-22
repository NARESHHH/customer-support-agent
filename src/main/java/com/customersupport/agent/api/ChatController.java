package com.customersupport.agent.api;

import com.customersupport.agent.agent.SupportAgentService;
import com.customersupport.agent.config.SupportProperties;
import com.customersupport.agent.tools.CustomerIdentity;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/api/v1/chat")
public class ChatController {

	private final SupportAgentService supportAgentService;
	private final SupportProperties properties;

	public ChatController(SupportAgentService supportAgentService, SupportProperties properties) {
		this.supportAgentService = supportAgentService;
		this.properties = properties;
	}

	@GetMapping
	public List<ConversationSummary> conversations(@AuthenticationPrincipal Jwt jwt) {
		return supportAgentService.conversations(jwt.getSubject());
	}

	@PostMapping
	public ChatResponseDto chat(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ChatRequestDto request) {
		validateLength(request.message());
		var conversationId = conversationId(request.conversationId());
		return ChatResponseDto.from(supportAgentService.chat(identity(jwt, conversationId), request.message()));
	}

	@DeleteMapping("/{conversationId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void deleteConversation(@AuthenticationPrincipal Jwt jwt, @PathVariable String conversationId) {
		supportAgentService.deleteConversation(identity(jwt, conversationId(conversationId)));
	}

	@PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public Flux<ServerSentEvent<?>> stream(
			@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ChatRequestDto request) {
		validateLength(request.message());
		return supportAgentService.stream(
				identity(jwt, conversationId(request.conversationId())), request.message());
	}

	private void validateLength(String message) {
		if (message.length() > properties.input().maxLength()) {
			throw new InvalidChatRequestException("The message exceeds the configured maximum length.");
		}
	}

	private String conversationId(String requestedId) {
		if (requestedId == null || requestedId.isBlank()) {
			return UUID.randomUUID().toString();
		}
		try {
			return UUID.fromString(requestedId).toString();
		}
		catch (IllegalArgumentException exception) {
			throw new InvalidChatRequestException("conversationId must be a valid UUID.");
		}
	}

	private CustomerIdentity identity(Jwt jwt, String conversationId) {
		return new CustomerIdentity(jwt.getSubject(), jwt.getClaimAsString("account_id"), conversationId);
	}
}
