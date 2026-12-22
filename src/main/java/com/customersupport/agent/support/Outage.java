package com.customersupport.agent.support;

import java.time.LocalDateTime;

public record Outage(
		String outageId,
		String zipCode,
		String summary,
		String status,
		LocalDateTime estimatedResolution) {
}
