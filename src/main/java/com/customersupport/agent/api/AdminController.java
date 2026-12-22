package com.customersupport.agent.api;

import com.customersupport.agent.cache.SemanticCacheRepository;
import com.customersupport.agent.escalation.Escalation;
import com.customersupport.agent.escalation.EscalationService;
import com.customersupport.agent.escalation.EscalationStatus;
import com.customersupport.agent.rag.KnowledgeBaseIngestor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {

	private final KnowledgeBaseIngestor ingestor;
	private final SemanticCacheRepository semanticCache;
	private final EscalationService escalationService;

	public AdminController(
			KnowledgeBaseIngestor ingestor,
			SemanticCacheRepository semanticCache,
			EscalationService escalationService) {
		this.ingestor = ingestor;
		this.semanticCache = semanticCache;
		this.escalationService = escalationService;
	}

	@PostMapping("/kb/ingest")
	public IngestResponse ingest() {
		return new IngestResponse(ingestor.ingest());
	}

	@DeleteMapping("/cache")
	public CacheClearResponse clearCache() {
		return new CacheClearResponse(semanticCache.deleteAll());
	}

	@GetMapping("/escalations")
	public java.util.List<Escalation> escalations(
			@RequestParam(defaultValue = "OPEN") EscalationStatus status) {
		return escalationService.findByStatus(status);
	}

	@PostMapping("/escalations/{escalationId}/resolve")
	public Escalation resolveEscalation(
			@PathVariable String escalationId,
			@AuthenticationPrincipal Jwt jwt) {
		return escalationService.resolve(escalationId, jwt.getSubject());
	}

	public record IngestResponse(int documentsChanged) {
	}

	public record CacheClearResponse(int entriesDeleted) {
	}
}
