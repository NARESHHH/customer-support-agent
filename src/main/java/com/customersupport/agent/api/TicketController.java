package com.customersupport.agent.api;

import com.customersupport.agent.support.SupportTicket;
import com.customersupport.agent.tickets.TicketWorkflowService;
import com.customersupport.agent.tools.CustomerIdentity;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tickets")
public class TicketController {

	private final TicketWorkflowService ticketWorkflowService;

	public TicketController(TicketWorkflowService ticketWorkflowService) {
		this.ticketWorkflowService = ticketWorkflowService;
	}

	@PostMapping("/drafts/{draftId}/confirm")
	public ResponseEntity<SupportTicket> confirm(
			@AuthenticationPrincipal Jwt jwt,
			@PathVariable String draftId) {
		var identity = identity(jwt);
		var confirmation = ticketWorkflowService.confirm(draftId, identity);
		return ResponseEntity.status(confirmation.created() ? HttpStatus.CREATED : HttpStatus.OK)
				.body(confirmation.ticket());
	}

	@GetMapping
	public List<SupportTicket> tickets(@AuthenticationPrincipal Jwt jwt) {
		return ticketWorkflowService.tickets(jwt.getClaimAsString("account_id"));
	}

	private CustomerIdentity identity(Jwt jwt) {
		return new CustomerIdentity(jwt.getSubject(), jwt.getClaimAsString("account_id"), null);
	}
}
