package com.customersupport.agent.tickets;

import java.util.Optional;

public interface TicketDraftRepository {

	void create(TicketDraft draft);

	Optional<TicketDraft> findForUpdate(String draftId);

	void markConfirmed(String draftId, String ticketId);
}
