package com.customersupport.agent.support;

public record Account(
		String accountId,
		String customerName,
		String planName,
		String serviceStatus,
		String zipCode) {
}
