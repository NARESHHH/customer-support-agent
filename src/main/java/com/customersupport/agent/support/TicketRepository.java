package com.customersupport.agent.support;

public interface TicketRepository {

	SupportTicket create(String accountId, String category, String description);
}
