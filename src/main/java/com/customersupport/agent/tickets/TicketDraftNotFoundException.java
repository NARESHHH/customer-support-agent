package com.customersupport.agent.tickets;

public class TicketDraftNotFoundException extends RuntimeException {

	public TicketDraftNotFoundException() {
		super("Ticket draft not found");
	}
}
