package com.customersupport.agent.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.customersupport.agent.cache.CacheabilityTracker;
import com.customersupport.agent.support.Account;
import com.customersupport.agent.support.AccountRepository;
import com.customersupport.agent.support.BillingRepository;
import com.customersupport.agent.support.Invoice;
import com.customersupport.agent.support.OutageRepository;
import com.customersupport.agent.support.SupportTicket;
import com.customersupport.agent.support.TicketRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;

class CustomerSupportToolsTest {

	private final AccountRepository accounts = mock(AccountRepository.class);
	private final BillingRepository billing = mock(BillingRepository.class);
	private final OutageRepository outages = mock(OutageRepository.class);
	private final TicketRepository tickets = mock(TicketRepository.class);
	private final CustomerSupportTools tools = new CustomerSupportTools(accounts, billing, outages, tickets);

	@BeforeEach
	void accountExists() {
		when(accounts.findById("ACC-1001"))
				.thenReturn(Optional.of(new Account("ACC-1001", "Avery Morgan", "Fiber 1 Gig", "ACTIVE", "98101")));
	}

	@Test
	void returnsVerifiedBillingSummary() {
		when(billing.findInvoicesByAccountId("ACC-1001"))
				.thenReturn(List.of(new Invoice("INV-1", "ACC-1001", LocalDate.now(), new BigDecimal("49.95"), "OPEN")));
		var tracker = new CacheabilityTracker();

		var result = tools.getBillingSummary("ACC-1001",
				new ToolContext(Map.of(CacheabilityTracker.KEY, tracker)));

		assertThat(result.found()).isTrue();
		assertThat(result.data().totalDue()).isEqualByComparingTo("49.95");
		assertThat(tracker.isPersonalized()).isTrue();
	}

	@Test
	void reportsMissingAccountsWithoutThrowingOrCreatingTickets() {
		when(accounts.findById("ACC-404")).thenReturn(Optional.empty());

		var lookup = tools.getAccount("ACC-404", null);
		var ticket = tools.createSupportTicket("ACC-404", "billing", "Question about an invoice", null);

		assertThat(lookup.found()).isFalse();
		assertThat(ticket.found()).isFalse();
		verify(tickets, never()).create("ACC-404", "billing", "Question about an invoice");
	}

	@Test
	void createsTicketAndReturnsItsIdentifier() {
		var expected = new SupportTicket("ticket-1", "ACC-1001", "connectivity", "Intermittent service", "OPEN",
				Instant.now());
		when(tickets.create("ACC-1001", "connectivity", "Intermittent service")).thenReturn(expected);

		var result = tools.createSupportTicket("ACC-1001", "connectivity", "Intermittent service", null);

		assertThat(result.data().ticketId()).isEqualTo("ticket-1");
	}

	@Test
	void marksTheRequestAsPersonalizedSoTheAnswerIsNeverCached() {
		var tracker = new CacheabilityTracker();

		tools.checkOutage("98101", new ToolContext(Map.of(CacheabilityTracker.KEY, tracker)));

		assertThat(tracker.isPersonalized()).isTrue();
	}
}
