package com.customersupport.agent.memory;

import com.customersupport.agent.cache.SemanticCacheRepository;
import com.customersupport.agent.config.SupportProperties;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.session.SessionService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class DataRetentionJobs {

	private static final Logger log = LoggerFactory.getLogger(DataRetentionJobs.class);
	private static final int BATCH_SIZE = 500;

	private final SemanticCacheRepository semanticCacheRepository;
	private final SessionService sessionService;
	private final DataRetentionRepository dataRetentionRepository;
	private final SupportProperties properties;

	public DataRetentionJobs(
			SemanticCacheRepository semanticCacheRepository,
			SessionService sessionService,
			DataRetentionRepository dataRetentionRepository,
			SupportProperties properties) {
		this.semanticCacheRepository = semanticCacheRepository;
		this.sessionService = sessionService;
		this.dataRetentionRepository = dataRetentionRepository;
		this.properties = properties;
	}

	@Scheduled(fixedDelayString = "${support.cache.cleanup-interval}",
			initialDelayString = "${support.cache.cleanup-interval}")
	public void purgeExpiredCache() {
		try {
			var deleted = semanticCacheRepository.deleteExpired(Instant.now(), BATCH_SIZE);
			if (deleted > 0) {
				log.info("Purged {} expired semantic-cache entries", deleted);
			}
		}
		catch (RuntimeException exception) {
			log.warn("Could not purge expired semantic-cache entries.", exception);
		}
	}

	@Scheduled(fixedDelayString = "${support.memory.cleanup-interval}",
			initialDelayString = "${support.memory.cleanup-interval}")
	public void purgeExpiredSessions() {
		try {
			var deleted = sessionService.deleteExpiredSessions(Instant.now());
			if (deleted > 0) {
				log.info("Purged {} expired sessions", deleted);
			}
		}
		catch (RuntimeException exception) {
			log.warn("Could not purge expired sessions.", exception);
		}
	}

	@Scheduled(fixedDelayString = "${support.memory.cleanup-interval}",
			initialDelayString = "${support.memory.cleanup-interval}")
	public void purgeRetainedRecords() {
		var now = Instant.now();
		try {
			var deleted = dataRetentionRepository.deleteToolAuditBefore(now.minus(properties.audit().retention()), BATCH_SIZE);
			if (deleted > 0) {
				log.info("Purged {} expired tool-audit records", deleted);
			}
		}
		catch (RuntimeException exception) {
			log.warn("Could not purge expired tool-audit records.", exception);
		}
		try {
			var deleted = dataRetentionRepository.deleteExpiredDraftsBefore(now.minus(Duration.ofDays(7)), BATCH_SIZE);
			if (deleted > 0) {
				log.info("Purged {} stale ticket drafts", deleted);
			}
		}
		catch (RuntimeException exception) {
			log.warn("Could not purge stale ticket drafts.", exception);
		}
	}
}
