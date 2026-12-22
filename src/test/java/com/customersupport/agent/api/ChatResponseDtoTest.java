package com.customersupport.agent.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.customersupport.agent.agent.SupportAgentService.ChatResult;
import com.customersupport.agent.agent.SupportAgentService.TokenUsage;
import com.customersupport.agent.tools.PendingAction;
import com.customersupport.agent.routing.Specialist;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ChatResponseDtoTest {

	@Test
	void includesPendingActionsAndPreservesEmptyLists() {
		var action = PendingAction.confirmTicket("draft-1", "billing", "Question about an invoice", Instant.now());
		var result = new ChatResult(
				"Answer", "conversation-1", new TokenUsage(1, 2, 3), false, false, "primary", List.of(action),
				Specialist.BILLING);

		assertThat(ChatResponseDto.from(result).pendingActions()).containsExactly(action);
		assertThat(ChatResponseDto.from(
				new ChatResult("Answer", "conversation-1", new TokenUsage(1, 2, 3), false, true, "degraded", List.of(),
						Specialist.GENERAL))
				.pendingActions()).isEmpty();
		assertThat(ChatResponseDto.from(result).degraded()).isFalse();
		assertThat(ChatResponseDto.from(result).route()).isEqualTo("primary");
		assertThat(ChatResponseDto.from(result).specialist()).isEqualTo(Specialist.BILLING);
	}

	@Test
	void humanHandoffActionOmitsTicketOnlyFields() throws Exception {
		var action = PendingAction.humanHandoff("12345678-1234-1234-1234-123456789012", "12345678");
		var json = JsonMapper.builder().build().writeValueAsString(action);

		assertThat(json).contains("\"type\":\"HUMAN_HANDOFF\"", "\"escalationId\"", "\"reference\"");
		assertThat(json).doesNotContain("draftId", "category", "description", "expiresAt");
	}
}
