package com.customersupport.agent.api;

import java.time.Instant;

public record ConversationSummary(String conversationId, Instant createdAt) {
}
