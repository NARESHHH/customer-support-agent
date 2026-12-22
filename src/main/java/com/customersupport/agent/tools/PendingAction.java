package com.customersupport.agent.tools;

import java.time.Instant;
import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record PendingAction(
		String type,
		String draftId,
		String category,
		String description,
		Instant expiresAt,
		String escalationId,
		String reference) {

	public static PendingAction confirmTicket(String draftId, String category, String description, Instant expiresAt) {
		return new PendingAction("CONFIRM_TICKET", draftId, category, description, expiresAt, null, null);
	}

	public static PendingAction humanHandoff(String escalationId, String reference) {
		return new PendingAction("HUMAN_HANDOFF", null, null, null, null, escalationId, reference);
	}
}
