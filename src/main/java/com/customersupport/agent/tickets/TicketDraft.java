package com.customersupport.agent.tickets;

import java.time.Instant;

public record TicketDraft(
		String draftId,
		String accountId,
		String username,
		String conversationId,
		String category,
		String description,
		String status,
		String ticketId,
		Instant createdAt,
		Instant expiresAt) {
}
