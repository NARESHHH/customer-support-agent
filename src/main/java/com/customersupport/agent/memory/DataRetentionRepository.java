package com.customersupport.agent.memory;

import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class DataRetentionRepository {

	private final JdbcClient jdbcClient;

	public DataRetentionRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	public int deleteToolAuditBefore(Instant cutoff, int batchSize) {
		var totalDeleted = 0;
		int deleted;
		do {
			deleted = jdbcClient.sql("""
							delete from tool_audit_log
							where id in (
								select id from tool_audit_log
								where occurred_at < :cutoff
								order by occurred_at
								limit :batchSize
							)
							""")
					.param("cutoff", Timestamp.from(cutoff))
					.param("batchSize", batchSize)
					.update();
			totalDeleted += deleted;
		} while (deleted == batchSize);
		return totalDeleted;
	}

	public int deleteExpiredDraftsBefore(Instant cutoff, int batchSize) {
		var totalDeleted = 0;
		int deleted;
		do {
			deleted = jdbcClient.sql("""
							delete from ticket_drafts
							where draft_id in (
								select draft_id from ticket_drafts
								where status = 'DRAFT' and expires_at < :cutoff
								order by expires_at
								limit :batchSize
							)
							""")
					.param("cutoff", Timestamp.from(cutoff))
					.param("batchSize", batchSize)
					.update();
			totalDeleted += deleted;
		} while (deleted == batchSize);
		return totalDeleted;
	}
}
