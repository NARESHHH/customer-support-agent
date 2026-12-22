package com.customersupport.agent.security;

public class DailyTokenLimitExceededException extends RuntimeException {

	private final long retryAfterSeconds;

	public DailyTokenLimitExceededException(long retryAfterSeconds) {
		super("The daily token budget has been reached.");
		this.retryAfterSeconds = retryAfterSeconds;
	}

	public long retryAfterSeconds() {
		return retryAfterSeconds;
	}
}
