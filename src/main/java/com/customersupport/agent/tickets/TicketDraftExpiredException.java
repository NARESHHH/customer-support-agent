package com.customersupport.agent.tickets;

public class TicketDraftExpiredException extends RuntimeException {

	public TicketDraftExpiredException() {
		super("Ticket draft has expired.");
	}
}
