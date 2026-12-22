package com.customersupport.agent.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.customersupport.agent.cache.CacheabilityTracker;
import com.customersupport.agent.escalation.Escalation;
import com.customersupport.agent.escalation.EscalationService;
import com.customersupport.agent.escalation.EscalationStatus;
import com.customersupport.agent.support.Account;
import com.customersupport.agent.support.AccountRepository;
import com.customersupport.agent.support.BillingRepository;
import com.customersupport.agent.support.Invoice;
import com.customersupport.agent.support.OutageRepository;
import com.customersupport.agent.tickets.TicketDraft;
import com.customersupport.agent.tickets.TicketWorkflowService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;

class CustomerSupportToolsTest {

	private final AccountRepository accounts = mock(AccountRepository.class);
	private final BillingRepository billing = mock(BillingRepository.class);
	private final OutageRepository outages = mock(OutageRepository.class);
	private final TicketWorkflowService ticketWorkflow = mock(TicketWorkflowService.class);
	private final EscalationService escalationService = mock(EscalationService.class);
	private final CustomerSupportTools tools =
			new CustomerSupportTools(accounts, billing, outages, ticketWorkflow, escalationService);
	private final CustomerIdentity identity = new CustomerIdentity("avery", "ACC-1001", "conversation-1");

	@BeforeEach
	void accountExists() {
		when(accounts.findById("ACC-1001"))
				.thenReturn(Optional.of(new Account("ACC-1001", "Avery Morgan", "Fiber 1 Gig", "ACTIVE", "98101")));
	}

	@Test
	void accountToolsUseSignedInIdentityAndNeverAcceptModelSuppliedAccountIds() {
		var result = tools.getAccount(context(identity, new CacheabilityTracker(), new PendingActions()));

		assertThat(result.found()).isTrue();
		assertThat(result.data().accountId()).isEqualTo("ACC-1001");
		verify(accounts).findById("ACC-1001");

		var callbacks = Arrays.stream(ToolCallbacks.from(tools)).toList();
		assertThat(callbacks.stream()
						.filter(callback -> callback.getToolDefinition().name().equals("getAccount"))
						.findFirst()
						.orElseThrow()
						.getToolDefinition()
						.inputSchema())
				.doesNotContain("accountId");
		assertThat(callbacks.stream()
						.filter(callback -> callback.getToolDefinition().name().equals("getBillingSummary"))
						.findFirst()
						.orElseThrow()
						.getToolDefinition()
						.inputSchema())
				.doesNotContain("accountId");
	}

	@Test
	void accountToolsReturnNotSignedInWhenIdentityIsMissing() {
		var account = tools.getAccount(null);
		var billingResult = tools.getBillingSummary(new ToolContext(Map.of()));
		var outage = tools.checkOutage(null, null);

		assertThat(account.found()).isFalse();
		assertThat(account.message()).isEqualTo("The customer is not signed in.");
		assertThat(billingResult.found()).isFalse();
		assertThat(billingResult.message()).isEqualTo("The customer is not signed in.");
		assertThat(outage.found()).isFalse();
		assertThat(outage.message()).isEqualTo("The customer is not signed in.");
	}

	@Test
	void totalDueExcludesPaidInvoicesAndMarksTheRequestPersonalized() {
		when(billing.findInvoicesByAccountId("ACC-1001"))
				.thenReturn(List.of(
						new Invoice("INV-1", "ACC-1001", LocalDate.now(), new BigDecimal("79.99"), "OPEN"),
						new Invoice("INV-2", "ACC-1001", LocalDate.now(), new BigDecimal("74.99"), "PAID")));
		var tracker = new CacheabilityTracker();

		var result = tools.getBillingSummary(context(identity, tracker, new PendingActions()));

		assertThat(result.found()).isTrue();
		assertThat(result.data().totalDue()).isEqualByComparingTo("79.99");
		assertThat(result.data().invoices()).hasSize(2);
		assertThat(tracker.isPersonalized()).isTrue();
	}

	@Test
	void checkOutageUsesTheSignedInAccountZipWhenNoZipIsSupplied() {
		var tracker = new CacheabilityTracker();
		when(outages.findOpenByZipCode("98101")).thenReturn(List.of());

		var result = tools.checkOutage(null, context(identity, tracker, new PendingActions()));

		assertThat(result.found()).isTrue();
		verify(accounts).findById("ACC-1001");
		verify(outages).findOpenByZipCode("98101");
		assertThat(tracker.isPersonalized()).isTrue();
	}

	@Test
	void draftSupportTicketPersistsDraftAndAddsPendingAction() {
		var expiresAt = Instant.now().plusSeconds(600);
		var draft = new TicketDraft(
				"draft-1", "ACC-1001", "avery", "conversation-1", "connectivity", "Intermittent service",
				"DRAFT", null, Instant.now(), expiresAt);
		when(ticketWorkflow.draft(identity, "connectivity", "Intermittent service")).thenReturn(draft);
		var pendingActions = new PendingActions();

		var result = tools.draftSupportTicket(
				"connectivity",
				"Intermittent service",
				context(identity, new CacheabilityTracker(), pendingActions));

		assertThat(result.found()).isTrue();
		assertThat(result.message()).contains("not created until you confirm it in the app");
		assertThat(pendingActions.all()).containsExactly(
				PendingAction.confirmTicket("draft-1", "connectivity", "Intermittent service", expiresAt));
		verify(ticketWorkflow).draft(identity, "connectivity", "Intermittent service");
	}

	@Test
	void ticketDraftToolDoesNotCreateWithoutIdentity() {
		var result = tools.draftSupportTicket("billing", "Question about an invoice", null);

		assertThat(result.found()).isFalse();
		assertThat(result.message()).isEqualTo("The customer is not signed in.");
	}

	@Test
	void requestHumanAgentOpensEscalationAndAddsPendingAction() {
		var escalation = new Escalation(
				"12345678-1234-1234-1234-123456789012",
				"ACC-1001",
				"avery",
				"conversation-1",
				"Customer requested a person",
				"Customer needs help with connectivity",
				EscalationStatus.OPEN,
				Instant.now(),
				null,
				null);
		when(escalationService.open(identity, "Customer requested a person", "Customer needs help with connectivity"))
				.thenReturn(escalation);
		var tracker = new CacheabilityTracker();
		var pendingActions = new PendingActions();

		var result = tools.requestHumanAgent(
				"Customer requested a person",
				"Customer needs help with connectivity",
				context(identity, tracker, pendingActions));

		assertThat(result.found()).isTrue();
		assertThat(result.message()).contains("12345678");
		assertThat(tracker.isPersonalized()).isTrue();
		assertThat(pendingActions.all()).containsExactly(
				PendingAction.humanHandoff(escalation.escalationId(), "12345678"));
		verify(escalationService).open(identity, "Customer requested a person", "Customer needs help with connectivity");
	}

	private static ToolContext context(
			CustomerIdentity identity,
			CacheabilityTracker tracker,
			PendingActions pendingActions) {
		return new ToolContext(Map.of(
				CustomerIdentity.KEY, identity,
				CacheabilityTracker.KEY, tracker,
				PendingActions.KEY, pendingActions));
	}
}
