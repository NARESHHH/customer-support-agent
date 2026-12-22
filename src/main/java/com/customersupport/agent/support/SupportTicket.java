package com.customersupport.agent.support;

import java.time.Instant;

public record SupportTicket(
		String ticketId,
		String accountId,
		String category,
		String description,
		String status,
		Instant createdAt) {
}
