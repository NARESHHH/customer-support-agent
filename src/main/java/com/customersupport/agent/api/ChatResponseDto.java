package com.customersupport.agent.api;

import com.customersupport.agent.agent.SupportAgentService.ChatResult;
import com.customersupport.agent.agent.SupportAgentService.TokenUsage;

public record ChatResponseDto(String answer, String conversationId, TokenUsage tokenUsage, boolean cached) {

	public static ChatResponseDto from(ChatResult result) {
		return new ChatResponseDto(result.answer(), result.conversationId(), result.tokenUsage(), result.cached());
	}
}
