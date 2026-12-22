package com.customersupport.agent.api;

public class InvalidChatRequestException extends RuntimeException {

	public InvalidChatRequestException(String message) {
		super(message);
	}
}
