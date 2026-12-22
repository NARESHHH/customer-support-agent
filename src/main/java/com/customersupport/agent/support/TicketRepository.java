package com.customersupport.agent.support;

import java.util.List;
import java.util.Optional;

public interface TicketRepository {

	SupportTicket create(String accountId, String category, String description, String createdBy, String conversationId);

	Optional<SupportTicket> findById(String ticketId);

	List<SupportTicket> findByAccountId(String accountId);
}
