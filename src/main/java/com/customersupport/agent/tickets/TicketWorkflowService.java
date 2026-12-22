package com.customersupport.agent.tickets;

import com.customersupport.agent.config.SupportProperties;
import com.customersupport.agent.support.SupportTicket;
import com.customersupport.agent.support.TicketRepository;
import com.customersupport.agent.tools.CustomerIdentity;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TicketWorkflowService {

	private final TicketDraftRepository ticketDraftRepository;
	private final TicketRepository ticketRepository;
	private final SupportProperties properties;
	private final MeterRegistry meterRegistry;

	public TicketWorkflowService(
			TicketDraftRepository ticketDraftRepository,
			TicketRepository ticketRepository,
			SupportProperties properties,
			MeterRegistry meterRegistry) {
		this.ticketDraftRepository = ticketDraftRepository;
		this.ticketRepository = ticketRepository;
		this.properties = properties;
		this.meterRegistry = meterRegistry;
		meterRegistry.counter("support.tickets.confirmed");
	}

	public TicketDraft draft(CustomerIdentity identity, String category, String description) {
		if (category == null || category.isBlank() || category.length() > 80) {
			throw new IllegalArgumentException("Ticket category must contain 1 to 80 characters.");
		}
		if (description == null || description.isBlank() || description.length() > 4000) {
			throw new IllegalArgumentException("Ticket description must contain 1 to 4000 characters.");
		}
		var now = Instant.now();
		var draft = new TicketDraft(
				UUID.randomUUID().toString(),
				identity.accountId(),
				identity.username(),
				identity.conversationId(),
				category,
				description,
				"DRAFT",
				null,
				now,
				now.plus(properties.tickets().draftTtl()));
		ticketDraftRepository.create(draft);
		return draft;
	}

	@Transactional
	public TicketConfirmation confirm(String draftId, CustomerIdentity identity) {
		var draft = ticketDraftRepository.findForUpdate(draftId).orElseThrow(TicketDraftNotFoundException::new);
		if (identity.accountId() == null || !identity.accountId().equals(draft.accountId())) {
			throw new TicketDraftNotFoundException();
		}
		if ("CONFIRMED".equals(draft.status())) {
			var ticket = ticketRepository.findById(draft.ticketId()).orElseThrow(TicketDraftNotFoundException::new);
			return new TicketConfirmation(ticket, false);
		}
		if (!draft.expiresAt().isAfter(Instant.now())) {
			throw new TicketDraftExpiredException();
		}
		var ticket = ticketRepository.create(
				draft.accountId(),
				draft.category(),
				draft.description(),
				identity.username(),
				draft.conversationId());
		ticketDraftRepository.markConfirmed(draftId, ticket.ticketId());
		meterRegistry.counter("support.tickets.confirmed").increment();
		return new TicketConfirmation(ticket, true);
	}

	public List<SupportTicket> tickets(String accountId) {
		return accountId == null ? List.of() : ticketRepository.findByAccountId(accountId);
	}

	public record TicketConfirmation(SupportTicket ticket, boolean created) {
	}
}
