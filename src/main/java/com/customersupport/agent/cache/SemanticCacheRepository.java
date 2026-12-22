package com.customersupport.agent.cache;

import com.pgvector.PGvector;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SemanticCacheRepository {

	private final JdbcClient jdbcClient;

	public SemanticCacheRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	public Optional<CacheHit> findBestMatch(float[] embedding, String cacheVersion, Instant now) {
		return jdbcClient.sql("""
						select id, answer, 1 - (embedding <=> :embedding) as similarity
						from semantic_cache
						where cache_version = :cacheVersion and expires_at > :now
						order by embedding <=> :embedding
						limit 1
						""")
				.param("embedding", new PGvector(embedding))
				.param("cacheVersion", cacheVersion)
				.param("now", Timestamp.from(now))
				.query((resultSet, rowNumber) -> new CacheHit(
						resultSet.getObject("id", UUID.class),
						resultSet.getString("answer"),
						resultSet.getDouble("similarity")))
				.optional();
	}

	public void store(String question, String answer, float[] embedding, String cacheVersion, Instant now,
			Instant expiresAt) {
		jdbcClient.sql("""
						insert into semantic_cache (id, question, answer, embedding, cache_version, created_at, expires_at)
						values (:id, :question, :answer, :embedding, :cacheVersion, :now, :expiresAt)
						""")
				.param("id", UUID.randomUUID())
				.param("question", question)
				.param("answer", answer)
				.param("embedding", new PGvector(embedding))
				.param("cacheVersion", cacheVersion)
				.param("now", Timestamp.from(now))
				.param("expiresAt", Timestamp.from(expiresAt))
				.update();
	}

	public int deleteExpired(Instant now, int batchSize) {
		if (batchSize < 1) {
			throw new IllegalArgumentException("batchSize must be positive.");
		}
		var totalDeleted = 0;
		int deleted;
		do {
			deleted = jdbcClient.sql("""
							delete from semantic_cache
							where id in (
								select id from semantic_cache
								where expires_at <= :now
								limit :batchSize
							)
							""")
					.param("now", Timestamp.from(now))
					.param("batchSize", batchSize)
					.update();
			totalDeleted += deleted;
		} while (deleted == batchSize);
		return totalDeleted;
	}

	public int deleteAll() {
		return jdbcClient.sql("delete from semantic_cache").update();
	}

	public record CacheHit(UUID id, String answer, double similarity) {
	}
}
