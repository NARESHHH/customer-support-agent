package com.customersupport.agent.escalation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface EscalationRepository {

	OpenResult open(Escalation escalation);

	Optional<Escalation> findOpenByConversation(String conversationId);

	Optional<Escalation> findById(String escalationId);

	List<Escalation> findByStatus(EscalationStatus status);

	void resolveIfOpen(String escalationId, String resolvedBy, Instant resolvedAt);

	record OpenResult(Escalation escalation, boolean created) {
	}
}
