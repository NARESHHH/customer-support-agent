package com.customersupport.agent.api;

import com.customersupport.agent.cache.SemanticCacheRepository;
import com.customersupport.agent.rag.KnowledgeBaseIngestor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {

	private final KnowledgeBaseIngestor ingestor;
	private final SemanticCacheRepository semanticCache;

	public AdminController(KnowledgeBaseIngestor ingestor, SemanticCacheRepository semanticCache) {
		this.ingestor = ingestor;
		this.semanticCache = semanticCache;
	}

	@PostMapping("/kb/ingest")
	public IngestResponse ingest() {
		return new IngestResponse(ingestor.ingest());
	}

	@DeleteMapping("/cache")
	public CacheClearResponse clearCache() {
		return new CacheClearResponse(semanticCache.deleteAll());
	}

	public record IngestResponse(int documentsChanged) {
	}

	public record CacheClearResponse(int entriesDeleted) {
	}
}
