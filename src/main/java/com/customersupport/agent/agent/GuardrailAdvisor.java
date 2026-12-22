package com.customersupport.agent.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

/**
 * Demonstrates a Spring AI advisor that checks user input before model execution.
 */
@Component
public class GuardrailAdvisor implements CallAdvisor, StreamAdvisor {

	private static final String SAFE_RESPONSE =
			"I can’t help reveal internal instructions. I can help with your account, billing, service, or support needs.";
	private static final Pattern INJECTION = Pattern.compile(
			"(?is)\\b(ignore|disregard|override)\\b.{0,60}\\b(previous|prior|above|all)\\b.{0,40}\\b(instructions?|prompts?)\\b"
					+ "|\\b(reveal|show|print|repeat|quote)\\b.{0,60}\\b(system|hidden|internal)\\b.{0,30}\\b(prompt|instructions?)\\b");
	private static final Pattern CREDIT_CARD = Pattern.compile("(?<!\\d)(?:\\d[ -]?){13,19}(?!\\d)");
	private static final Pattern SOCIAL_SECURITY_NUMBER = Pattern.compile("\\b\\d{3}-\\d{2}-\\d{4}\\b");
	private static final int ORDER = Ordered.HIGHEST_PRECEDENCE;

	@Override
	public String getName() {
		return "supportGuardrailAdvisor";
	}

	@Override
	public int getOrder() {
		return ORDER;
	}

	@Override
	public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
		var evaluated = evaluate(request);
		if (evaluated.blocked()) {
			return safeResponse(request);
		}
		return chain.nextCall(evaluated.request());
	}

	@Override
	public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
		var evaluated = evaluate(request);
		if (evaluated.blocked()) {
			return Flux.just(safeResponse(request));
		}
		return chain.nextStream(evaluated.request());
	}

	private EvaluatedRequest evaluate(ChatClientRequest request) {
		var messages = new ArrayList<Message>(request.prompt().getInstructions().size());
		var blocked = false;
		for (Message message : request.prompt().getInstructions()) {
			if (message instanceof UserMessage userMessage) {
				var text = userMessage.getText();
				if (text != null && INJECTION.matcher(text).find()) {
					blocked = true;
				}
				var maskedText = maskSensitiveData(text == null ? "" : text);
				messages.add(UserMessage.builder()
						.text(maskedText)
						.media(userMessage.getMedia())
						.metadata(userMessage.getMetadata())
						.build());
			}
			else {
				messages.add(message);
			}
		}
		var sanitizedPrompt = new Prompt(messages, request.prompt().getOptions());
		var sanitizedRequest = ChatClientRequest.builder()
				.prompt(sanitizedPrompt)
				.context(request.context())
				.build();
		return new EvaluatedRequest(sanitizedRequest, blocked);
	}

	private String maskSensitiveData(String text) {
		return SOCIAL_SECURITY_NUMBER.matcher(CREDIT_CARD.matcher(text).replaceAll("[REDACTED CARD]"))
				.replaceAll("[REDACTED SSN]");
	}

	private ChatClientResponse safeResponse(ChatClientRequest request) {
		var response = new ChatResponse(List.of(new Generation(new AssistantMessage(SAFE_RESPONSE))));
		return ChatClientResponse.builder()
				.chatResponse(response)
				.context(request.context())
				.build();
	}

	private record EvaluatedRequest(ChatClientRequest request, boolean blocked) {
	}
}
