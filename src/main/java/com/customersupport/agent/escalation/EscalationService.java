package com.customersupport.agent.escalation;

import com.customersupport.agent.tools.CustomerIdentity;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class EscalationService {

	private final EscalationRepository repository;
	private final Clock clock;
	private final MeterRegistry meterRegistry;

	public EscalationService(EscalationRepository repository, Clock clock, MeterRegistry meterRegistry) {
		this.repository = repository;
		this.clock = clock;
		this.meterRegistry = meterRegistry;
		meterRegistry.counter("support.escalations.opened");
	}

	public Escalation open(CustomerIdentity identity, String reason, String summary) {
		if (identity.accountId() == null) {
			throw new IllegalArgumentException("A customer account is required to open an escalation.");
		}
		var existing = repository.findOpenByConversation(identity.conversationId());
		if (existing.isPresent()) {
			return existing.get();
		}
		var result = repository.open(new Escalation(
				UUID.randomUUID().toString(),
				identity.accountId(),
				identity.username(),
				identity.conversationId(),
				truncate(reason, 300),
				truncate(summary, 500),
				EscalationStatus.OPEN,
				clock.instant(),
				null,
				null));
		if (result.created()) {
			meterRegistry.counter("support.escalations.opened").increment();
		}
		return result.escalation();
	}

	public List<Escalation> findByStatus(EscalationStatus status) {
		return repository.findByStatus(status);
	}

	public Escalation resolve(String escalationId, String resolvedBy) {
		repository.resolveIfOpen(escalationId, resolvedBy, clock.instant());
		return repository.findById(escalationId).orElseThrow(EscalationNotFoundException::new);
	}

	private static String truncate(String value, int maxLength) {
		if (value == null) {
			return null;
		}
		return value.length() <= maxLength ? value : value.substring(0, maxLength);
	}
}
