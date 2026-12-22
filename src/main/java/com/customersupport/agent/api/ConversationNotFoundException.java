package com.customersupport.agent.api;

public class ConversationNotFoundException extends RuntimeException {

	public ConversationNotFoundException() {
		super("Conversation not found");
	}
}
