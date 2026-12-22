package com.customersupport.agent.auth;

public record AppUser(
		String username,
		String passwordHash,
		String accountId,
		String role,
		boolean enabled) {
}
