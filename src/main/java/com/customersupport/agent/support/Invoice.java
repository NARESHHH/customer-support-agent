package com.customersupport.agent.support;

import java.math.BigDecimal;
import java.time.LocalDate;

public record Invoice(String invoiceId, String accountId, LocalDate dueDate, BigDecimal amountDue, String status) {
}
