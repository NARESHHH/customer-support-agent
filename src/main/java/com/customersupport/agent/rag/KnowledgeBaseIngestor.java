package com.customersupport.agent.rag;

import com.customersupport.agent.cache.SemanticCacheRepository;
import com.customersupport.agent.config.SupportProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Demonstrates document chunking, metadata, and vector-store ingestion for RAG.
 */
@Service
public class KnowledgeBaseIngestor {

	private final JdbcClient jdbcClient;
	private final VectorStore vectorStore;
	private final TokenTextSplitter splitter;
	private final ResourcePatternResolver resourcePatternResolver;
	private final SupportProperties properties;
	private final SemanticCacheRepository semanticCache;

	public KnowledgeBaseIngestor(
			JdbcClient jdbcClient,
			VectorStore vectorStore,
			ResourcePatternResolver resourcePatternResolver,
			SupportProperties properties,
			SemanticCacheRepository semanticCache) {
		this.jdbcClient = jdbcClient;
		this.vectorStore = vectorStore;
		this.resourcePatternResolver = resourcePatternResolver;
		this.properties = properties;
		this.semanticCache = semanticCache;
		this.splitter = new TokenTextSplitter();
	}

	@EventListener(ApplicationReadyEvent.class)
	@Transactional
	public void ingestOnStartup() {
		if (properties.kb().ingestOnStartup()) {
			ingest();
		}
	}

	@Transactional
	public int ingest() {
		try {
			var pattern = properties.kb().location().endsWith("/")
					? properties.kb().location() + "*.md"
					: properties.kb().location() + "/*.md";
			var resources = resourcePatternResolver.getResources(pattern);
			var ingested = 0;
			for (var resource : resources) {
				ingested += ingest(resource);
			}
			if (ingested > 0) {
				semanticCache.deleteAll();
			}
			return ingested;
		}
		catch (IOException exception) {
			throw new IllegalStateException("Could not read the support knowledge base.", exception);
		}
	}

	private int ingest(Resource resource) throws IOException {
		var source = resource.getFilename();
		String content;
		try (var inputStream = resource.getInputStream()) {
			content = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
		}
		var contentHash = sha256(properties.ai().embeddingModelId() + "\n" + content);
		var alreadyIngested = jdbcClient.sql("""
						select count(*) from kb_documents
						where source_filename = :source and content_hash = :contentHash
						""")
				.param("source", source)
				.param("contentHash", contentHash)
				.query(Long.class)
				.single();
		if (alreadyIngested > 0) {
			return 0;
		}

		var filter = new FilterExpressionBuilder().eq("source", source).build();
		vectorStore.delete(filter);
		var metadata = Map.<String, Object>of("source", source, "contentHash", contentHash);
		List<Document> chunks = splitter.split(new Document(content, metadata));
		vectorStore.add(chunks);
		jdbcClient.sql("""
						insert into kb_documents (source_filename, content_hash, chunk_count, ingested_at)
						values (:source, :contentHash, :chunkCount, current_timestamp)
						on conflict (source_filename) do update
						set content_hash = excluded.content_hash,
							chunk_count = excluded.chunk_count,
							ingested_at = excluded.ingested_at
						""")
				.param("source", source)
				.param("contentHash", contentHash)
				.param("chunkCount", chunks.size())
				.update();
		return 1;
	}

	private String sha256(String content) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
					.digest(content.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is not available.", exception);
		}
	}
}
