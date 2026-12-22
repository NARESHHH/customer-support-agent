package com.customersupport.agent.support;

import java.util.List;

public interface BillingRepository {

	List<Invoice> findInvoicesByAccountId(String accountId);
}
