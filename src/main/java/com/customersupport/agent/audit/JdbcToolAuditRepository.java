package com.customersupport.agent.audit;

import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcToolAuditRepository implements ToolAuditRepository {

	private final JdbcClient jdbcClient;

	public JdbcToolAuditRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	@Override
	public void record(
			String username,
			String accountId,
			String conversationId,
			String toolName,
			String arguments,
			boolean success,
			String resultMessage,
			long durationMs) {
		jdbcClient.sql("""
						insert into tool_audit_log (
							occurred_at, username, account_id, conversation_id, tool_name, arguments,
							success, result_message, duration_ms
						)
						values (
							:occurredAt, :username, :accountId, :conversationId, :toolName, :arguments,
							:success, :resultMessage, :durationMs
						)
						""")
				.param("occurredAt", Timestamp.from(Instant.now()))
				.param("username", username)
				.param("accountId", accountId)
				.param("conversationId", conversationId)
				.param("toolName", toolName)
				.param("arguments", arguments)
				.param("success", success)
				.param("resultMessage", resultMessage)
				.param("durationMs", durationMs)
				.update();
	}
}
