package com.customersupport.agent.tools;

import com.customersupport.agent.cache.CacheabilityTracker;
import com.customersupport.agent.support.Account;
import com.customersupport.agent.support.AccountRepository;
import com.customersupport.agent.support.BillingRepository;
import com.customersupport.agent.support.BillingSummary;
import com.customersupport.agent.support.Outage;
import com.customersupport.agent.support.OutageRepository;
import com.customersupport.agent.support.SupportTicket;
import com.customersupport.agent.support.TicketRepository;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * Exposes narrowly scoped support operations as Spring AI function tools.
 */
@Component
public class CustomerSupportTools {

	private final AccountRepository accountRepository;
	private final BillingRepository billingRepository;
	private final OutageRepository outageRepository;
	private final TicketRepository ticketRepository;

	public CustomerSupportTools(
			AccountRepository accountRepository,
			BillingRepository billingRepository,
			OutageRepository outageRepository,
			TicketRepository ticketRepository) {
		this.accountRepository = accountRepository;
		this.billingRepository = billingRepository;
		this.outageRepository = outageRepository;
		this.ticketRepository = ticketRepository;
	}

	@Tool(name = "getAccount", description = "Look up a customer's account plan and service status by account ID.")
	public ToolResult<Account> getAccount(
			@ToolParam(description = "The customer's account ID, for example ACC-1001.") String accountId,
			ToolContext toolContext) {
		CacheabilityTracker.markPersonalizedIn(toolContext);
		return accountRepository.findById(accountId)
				.map(account -> new ToolResult<>(true, "Account found.", account))
				.orElseGet(() -> new ToolResult<>(false, "No account was found for that account ID.", null));
	}

	@Tool(name = "getBillingSummary", description = "Return the invoices and total amount due for a customer account.")
	public ToolResult<BillingSummary> getBillingSummary(
			@ToolParam(description = "The customer's account ID.") String accountId,
			ToolContext toolContext) {
		CacheabilityTracker.markPersonalizedIn(toolContext);
		if (accountRepository.findById(accountId).isEmpty()) {
			return new ToolResult<>(false, "No account was found for that account ID.", null);
		}
		var invoices = billingRepository.findInvoicesByAccountId(accountId);
		var totalDue = invoices.stream()
				.map(invoice -> invoice.amountDue() == null ? BigDecimal.ZERO : invoice.amountDue())
				.reduce(BigDecimal.ZERO, BigDecimal::add);
		return new ToolResult<>(true, "Billing summary found.", new BillingSummary(accountId, totalDue, invoices));
	}

	@Tool(name = "checkOutage", description = "Check for active network outages affecting a postal ZIP code.")
	public ToolResult<List<Outage>> checkOutage(
			@ToolParam(description = "The five-digit ZIP code where service is affected.") String zipCode,
			ToolContext toolContext) {
		CacheabilityTracker.markPersonalizedIn(toolContext);
		var outages = outageRepository.findOpenByZipCode(zipCode);
		return new ToolResult<>(true,
				outages.isEmpty() ? "No active outage is listed for this ZIP code." : "Active outage information found.",
				outages);
	}

	@Tool(name = "createSupportTicket", description = "Create a support ticket for an account and return its ticket ID.")
	public ToolResult<SupportTicket> createSupportTicket(
			@ToolParam(description = "The customer's account ID.") String accountId,
			@ToolParam(description = "A short category such as billing, connectivity, or equipment.") String category,
			@ToolParam(description = "A concise description of the customer's issue.") String description,
			ToolContext toolContext) {
		CacheabilityTracker.markPersonalizedIn(toolContext);
		if (accountRepository.findById(accountId).isEmpty()) {
			return new ToolResult<>(false, "No account was found; no support ticket was created.", null);
		}
		return new ToolResult<>(true, "Support ticket created.", ticketRepository.create(accountId, category, description));
	}
}
