package com.customersupport.agent.tickets;

import java.sql.Timestamp;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcTicketDraftRepository implements TicketDraftRepository {

	private final JdbcClient jdbcClient;

	public JdbcTicketDraftRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	@Override
	public void create(TicketDraft draft) {
		jdbcClient.sql("""
						insert into ticket_drafts (
							draft_id, account_id, username, conversation_id, category, description, status,
							ticket_id, created_at, expires_at
						)
						values (
							:draftId, :accountId, :username, :conversationId, :category, :description, :status,
							:ticketId, :createdAt, :expiresAt
						)
						""")
				.param("draftId", draft.draftId())
				.param("accountId", draft.accountId())
				.param("username", draft.username())
				.param("conversationId", draft.conversationId())
				.param("category", draft.category())
				.param("description", draft.description())
				.param("status", draft.status())
				.param("ticketId", draft.ticketId())
				.param("createdAt", Timestamp.from(draft.createdAt()))
				.param("expiresAt", Timestamp.from(draft.expiresAt()))
				.update();
	}

	@Override
	public Optional<TicketDraft> findForUpdate(String draftId) {
		return jdbcClient.sql("""
						select draft_id, account_id, username, conversation_id, category, description, status,
							ticket_id, created_at, expires_at
						from ticket_drafts
						where draft_id = :draftId
						for update
						""")
				.param("draftId", draftId)
				.query((resultSet, rowNumber) -> new TicketDraft(
						resultSet.getString("draft_id"),
						resultSet.getString("account_id"),
						resultSet.getString("username"),
						resultSet.getString("conversation_id"),
						resultSet.getString("category"),
						resultSet.getString("description"),
						resultSet.getString("status"),
						resultSet.getString("ticket_id"),
						resultSet.getTimestamp("created_at").toInstant(),
						resultSet.getTimestamp("expires_at").toInstant()))
				.optional();
	}

	@Override
	public void markConfirmed(String draftId, String ticketId) {
		int updated = jdbcClient.sql("""
						update ticket_drafts
						set status = 'CONFIRMED', ticket_id = :ticketId
						where draft_id = :draftId and status = 'DRAFT'
						""")
				.param("draftId", draftId)
				.param("ticketId", ticketId)
				.update();
		if (updated != 1) {
			throw new IllegalStateException("Ticket draft could not be confirmed.");
		}
	}
}
