package com.customersupport.agent.escalation;

public class EscalationNotFoundException extends RuntimeException {

	public EscalationNotFoundException() {
		super("Escalation not found");
	}
}
