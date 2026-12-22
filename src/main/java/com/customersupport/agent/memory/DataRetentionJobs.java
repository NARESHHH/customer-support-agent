package com.customersupport.agent.memory;

import com.customersupport.agent.cache.SemanticCacheRepository;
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

	public DataRetentionJobs(
			SemanticCacheRepository semanticCacheRepository,
			SessionService sessionService) {
		this.semanticCacheRepository = semanticCacheRepository;
		this.sessionService = sessionService;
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
}
