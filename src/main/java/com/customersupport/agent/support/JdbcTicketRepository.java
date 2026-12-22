package com.customersupport.agent.support;

import java.sql.Timestamp;
import java.time.Instant;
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
	public SupportTicket create(String accountId, String category, String description) {
		var ticket = new SupportTicket(UUID.randomUUID().toString(), accountId, category, description, "OPEN", Instant.now());
		jdbcClient.sql("""
						insert into tickets (ticket_id, account_id, category, description, status, created_at)
						values (:ticketId, :accountId, :category, :description, :status, :createdAt)
						""")
				.param("ticketId", ticket.ticketId())
				.param("accountId", ticket.accountId())
				.param("category", ticket.category())
				.param("description", ticket.description())
				.param("status", ticket.status())
				.param("createdAt", Timestamp.from(ticket.createdAt()))
				.update();
		return ticket;
	}
}
