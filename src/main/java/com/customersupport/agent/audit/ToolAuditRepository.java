package com.customersupport.agent.audit;

public interface ToolAuditRepository {

	void record(
			String username,
			String accountId,
			String conversationId,
			String toolName,
			String arguments,
			boolean success,
			String resultMessage,
			long durationMs);
}
