package com.customersupport.agent.support;

import java.math.BigDecimal;
import java.util.List;

public record BillingSummary(String accountId, BigDecimal totalDue, List<Invoice> invoices) {
	public BillingSummary {
		invoices = List.copyOf(invoices);
	}
}
