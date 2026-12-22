package com.customersupport.agent.escalation;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcEscalationRepository implements EscalationRepository {

	private static final String COLUMNS = """
			escalation_id, account_id, username, conversation_id, reason, summary, status,
			created_at, resolved_at, resolved_by
			""";

	private final JdbcClient jdbcClient;

	public JdbcEscalationRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	@Override
	public OpenResult open(Escalation escalation) {
		var inserted = jdbcClient.sql("""
						insert into escalations (
							escalation_id, account_id, username, conversation_id, reason, summary,
							status, created_at, resolved_at, resolved_by
						)
						values (
							:escalationId, :accountId, :username, :conversationId, :reason, :summary,
							'OPEN', :createdAt, null, null
						)
						on conflict (conversation_id) where status = 'OPEN' do nothing
						returning
						""" + COLUMNS)
				.param("escalationId", escalation.escalationId())
				.param("accountId", escalation.accountId())
				.param("username", escalation.username())
				.param("conversationId", escalation.conversationId())
				.param("reason", escalation.reason())
				.param("summary", escalation.summary())
				.param("createdAt", Timestamp.from(escalation.createdAt()))
				.query(this::map)
				.optional();
		return inserted.map(created -> new OpenResult(created, true))
				.orElseGet(() -> findOpenByConversation(escalation.conversationId())
						.map(existing -> new OpenResult(existing, false))
						.orElseThrow(() -> new IllegalStateException(
								"The open escalation could not be read after a conflict.")));
	}

	@Override
	public Optional<Escalation> findOpenByConversation(String conversationId) {
		return jdbcClient.sql("select " + COLUMNS + " from escalations where conversation_id = :conversationId and status = 'OPEN'")
				.param("conversationId", conversationId)
				.query(this::map)
				.optional();
	}

	@Override
	public Optional<Escalation> findById(String escalationId) {
		return jdbcClient.sql("select " + COLUMNS + " from escalations where escalation_id = :escalationId")
				.param("escalationId", escalationId)
				.query(this::map)
				.optional();
	}

	@Override
	public List<Escalation> findByStatus(EscalationStatus status) {
		return jdbcClient.sql("""
						select %s
						from escalations
						where status = :status
						order by created_at desc
						limit 100
						""".formatted(COLUMNS))
				.param("status", status.name())
				.query(this::map)
				.list();
	}

	@Override
	public void resolveIfOpen(String escalationId, String resolvedBy, java.time.Instant resolvedAt) {
		jdbcClient.sql("""
						update escalations
						set status = 'RESOLVED', resolved_at = :resolvedAt, resolved_by = :resolvedBy
						where escalation_id = :escalationId and status = 'OPEN'
						""")
				.param("escalationId", escalationId)
				.param("resolvedBy", resolvedBy)
				.param("resolvedAt", Timestamp.from(resolvedAt))
				.update();
	}

	private Escalation map(java.sql.ResultSet row, int rowNumber) throws java.sql.SQLException {
		var resolvedAt = row.getTimestamp("resolved_at");
		return new Escalation(
				row.getString("escalation_id"),
				row.getString("account_id"),
				row.getString("username"),
				row.getString("conversation_id"),
				row.getString("reason"),
				row.getString("summary"),
				EscalationStatus.valueOf(row.getString("status")),
				row.getTimestamp("created_at").toInstant(),
				resolvedAt == null ? null : resolvedAt.toInstant(),
				row.getString("resolved_by"));
	}
}
