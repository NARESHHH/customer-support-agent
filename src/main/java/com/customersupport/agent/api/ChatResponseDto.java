package com.customersupport.agent.api;

import com.customersupport.agent.agent.SupportAgentService.ChatResult;
import com.customersupport.agent.agent.SupportAgentService.TokenUsage;
import com.customersupport.agent.tools.PendingAction;
import com.customersupport.agent.routing.Specialist;
import java.util.List;

public record ChatResponseDto(
		String answer,
		String conversationId,
		TokenUsage tokenUsage,
		boolean cached,
		boolean degraded,
		String route,
		List<PendingAction> pendingActions,
		Specialist specialist) {

	public static ChatResponseDto from(ChatResult result) {
		return new ChatResponseDto(
				result.answer(),
				result.conversationId(),
				result.tokenUsage(),
				result.cached(),
				result.degraded(),
				result.route(),
				result.pendingActions(),
				result.specialist());
	}
}
