package com.customersupport.agent.tools;

import com.customersupport.agent.cache.CacheabilityTracker;
import com.customersupport.agent.escalation.Escalation;
import com.customersupport.agent.escalation.EscalationService;
import com.customersupport.agent.support.Account;
import com.customersupport.agent.support.AccountRepository;
import com.customersupport.agent.support.BillingRepository;
import com.customersupport.agent.support.BillingSummary;
import com.customersupport.agent.support.Outage;
import com.customersupport.agent.support.OutageRepository;
import com.customersupport.agent.tickets.TicketDraft;
import com.customersupport.agent.tickets.TicketWorkflowService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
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
	private final TicketWorkflowService ticketWorkflowService;
	private final EscalationService escalationService;

	public CustomerSupportTools(
			AccountRepository accountRepository,
			BillingRepository billingRepository,
			OutageRepository outageRepository,
			TicketWorkflowService ticketWorkflowService,
			EscalationService escalationService) {
		this.accountRepository = accountRepository;
		this.billingRepository = billingRepository;
		this.outageRepository = outageRepository;
		this.ticketWorkflowService = ticketWorkflowService;
		this.escalationService = escalationService;
	}

	@Tool(name = "getAccount", description = "Look up the signed-in customer's account plan and service status.")
	public ToolResult<Account> getAccount(ToolContext toolContext) {
		CacheabilityTracker.markPersonalizedIn(toolContext);
		var identity = CustomerIdentity.from(toolContext).orElse(null);
		if (identity == null || identity.accountId() == null) {
			return new ToolResult<>(false, "The customer is not signed in.", null);
		}
		var accountId = identity.accountId();
		return accountRepository.findById(accountId)
				.map(account -> new ToolResult<>(true, "Account found.", account))
				.orElseGet(() -> new ToolResult<>(false, "No account was found for the signed-in customer.", null));
	}

	@Tool(name = "getBillingSummary", description = "Return invoices and the total amount due for the signed-in customer.")
	public ToolResult<BillingSummary> getBillingSummary(ToolContext toolContext) {
		CacheabilityTracker.markPersonalizedIn(toolContext);
		var identity = CustomerIdentity.from(toolContext).orElse(null);
		if (identity == null || identity.accountId() == null) {
			return new ToolResult<>(false, "The customer is not signed in.", null);
		}
		var accountId = identity.accountId();
		if (accountRepository.findById(accountId).isEmpty()) {
			return new ToolResult<>(false, "No account was found for the signed-in customer.", null);
		}
		var invoices = billingRepository.findInvoicesByAccountId(accountId);
		var totalDue = invoices.stream()
				.filter(invoice -> !"PAID".equalsIgnoreCase(invoice.status()))
				.map(invoice -> invoice.amountDue() == null ? BigDecimal.ZERO : invoice.amountDue())
				.reduce(BigDecimal.ZERO, BigDecimal::add);
		return new ToolResult<>(true, "Billing summary found.", new BillingSummary(accountId, totalDue, invoices));
	}

	@Tool(name = "checkOutage", description = "Check for active network outages affecting the signed-in customer's ZIP code.")
	public ToolResult<List<Outage>> checkOutage(
			@ToolParam(description = "Optional five-digit ZIP code; omitted uses the signed-in customer's ZIP code.",
					required = false) String zipCode,
			ToolContext toolContext) {
		CacheabilityTracker.markPersonalizedIn(toolContext);
		var identity = CustomerIdentity.from(toolContext).orElse(null);
		if (identity == null || identity.accountId() == null) {
			return new ToolResult<>(false, "The customer is not signed in.", null);
		}
		if (zipCode == null || zipCode.isBlank()) {
			var account = accountRepository.findById(identity.accountId());
			if (account.isEmpty()) {
				return new ToolResult<>(false, "No account was found for the signed-in customer.", null);
			}
			zipCode = account.get().zipCode();
		}
		var outages = outageRepository.findOpenByZipCode(zipCode.trim());
		return new ToolResult<>(true,
				outages.isEmpty() ? "No active outage is listed for this ZIP code." : "Active outage information found.",
				outages);
	}

	@Tool(name = "draftSupportTicket",
			description = "Prepare a support ticket draft only. The customer must confirm it in the app before a ticket is created.")
	public ToolResult<PendingAction> draftSupportTicket(
			@ToolParam(description = "A short category such as billing, connectivity, or equipment.") String category,
			@ToolParam(description = "A concise description of the customer's issue.") String description,
			ToolContext toolContext) {
		CacheabilityTracker.markPersonalizedIn(toolContext);
		var identity = CustomerIdentity.from(toolContext).orElse(null);
		if (identity == null || identity.accountId() == null) {
			return new ToolResult<>(false, "The customer is not signed in.", null);
		}
		TicketDraft draft = ticketWorkflowService.draft(identity, category, description);
		var action = PendingAction.confirmTicket(draft.draftId(), draft.category(), draft.description(), draft.expiresAt());
		if (toolContext.getContext().get(PendingActions.KEY) instanceof PendingActions pendingActions) {
			pendingActions.add(action);
		}
		return new ToolResult<>(true, "Draft prepared. It is not created until you confirm it in the app.", action);
	}

	@Tool(name = "requestHumanAgent",
			description = "Hand the conversation to a human support agent when the customer asks for a person or the issue cannot be resolved here.")
	public ToolResult<PendingAction> requestHumanAgent(
			@ToolParam(description = "A short explanation of why the conversation needs human support.") String reason,
			@ToolParam(description = "A concise summary of the customer's issue using only known facts.") String summary,
			ToolContext toolContext) {
		CacheabilityTracker.markPersonalizedIn(toolContext);
		var identity = CustomerIdentity.from(toolContext).orElse(null);
		if (identity == null || identity.accountId() == null) {
			return new ToolResult<>(false, "The customer is not signed in.", null);
		}
		Escalation escalation = escalationService.open(identity, reason, summary);
		String reference = escalation.escalationId().substring(0, 8).toUpperCase(Locale.ROOT);
		var action = PendingAction.humanHandoff(escalation.escalationId(), reference);
		if (toolContext.getContext().get(PendingActions.KEY) instanceof PendingActions pendingActions) {
			pendingActions.add(action);
		}
		return new ToolResult<>(true, "Human support was requested. Reference: " + reference + ".", action);
	}
}
