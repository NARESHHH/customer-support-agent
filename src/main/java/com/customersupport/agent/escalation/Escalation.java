package com.customersupport.agent.escalation;

import java.time.Instant;

public record Escalation(
		String escalationId,
		String accountId,
		String username,
		String conversationId,
		String reason,
		String summary,
		EscalationStatus status,
		Instant createdAt,
		Instant resolvedAt,
		String resolvedBy) {
}
