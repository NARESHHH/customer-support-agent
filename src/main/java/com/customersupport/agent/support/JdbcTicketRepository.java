package com.customersupport.agent.support;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcTicketRepository implements TicketRepository {

	private final JdbcClient jdbcClient;

	public JdbcTicketRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	@Override
	public SupportTicket create(
			String accountId,
			String category,
			String description,
			String createdBy,
			String conversationId) {
		var ticket = new SupportTicket(UUID.randomUUID().toString(), accountId, category, description, "OPEN", Instant.now());
		jdbcClient.sql("""
						insert into tickets (
							ticket_id, account_id, category, description, status, created_at, created_by, conversation_id
						)
						values (
							:ticketId, :accountId, :category, :description, :status, :createdAt, :createdBy, :conversationId
						)
						""")
				.param("ticketId", ticket.ticketId())
				.param("accountId", ticket.accountId())
				.param("category", ticket.category())
				.param("description", ticket.description())
				.param("status", ticket.status())
				.param("createdAt", Timestamp.from(ticket.createdAt()))
				.param("createdBy", createdBy)
				.param("conversationId", conversationId)
				.update();
		return ticket;
	}

	@Override
	public Optional<SupportTicket> findById(String ticketId) {
		return jdbcClient.sql("""
						select ticket_id, account_id, category, description, status, created_at
						from tickets
						where ticket_id = :ticketId
						""")
				.param("ticketId", ticketId)
				.query((resultSet, rowNumber) -> new SupportTicket(
						resultSet.getString("ticket_id"),
						resultSet.getString("account_id"),
						resultSet.getString("category"),
						resultSet.getString("description"),
						resultSet.getString("status"),
						resultSet.getTimestamp("created_at").toInstant()))
				.optional();
	}

	@Override
	public List<SupportTicket> findByAccountId(String accountId) {
		return jdbcClient.sql("""
						select ticket_id, account_id, category, description, status, created_at
						from tickets
						where account_id = :accountId
						order by created_at desc
						""")
				.param("accountId", accountId)
				.query((resultSet, rowNumber) -> new SupportTicket(
						resultSet.getString("ticket_id"),
						resultSet.getString("account_id"),
						resultSet.getString("category"),
						resultSet.getString("description"),
						resultSet.getString("status"),
						resultSet.getTimestamp("created_at").toInstant()))
				.list();
	}
}
