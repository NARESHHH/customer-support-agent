package com.customersupport.agent.tools;

import java.util.Optional;
import org.springframework.ai.chat.model.ToolContext;

public record CustomerIdentity(String username, String accountId, String conversationId) {

	public static final String KEY = "support.customer";

	public static Optional<CustomerIdentity> from(ToolContext toolContext) {
		if (toolContext == null) {
			return Optional.empty();
		}
		var context = toolContext.getContext();
		if (context == null) {
			return Optional.empty();
		}
		var value = context.get(KEY);
		return value instanceof CustomerIdentity identity ? Optional.of(identity) : Optional.empty();
	}
}
