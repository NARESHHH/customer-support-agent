package com.customersupport.agent.memory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class FailedTurnEventRepository {

	private final JdbcClient jdbcClient;

	public FailedTurnEventRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	public void delete(String sessionId, String eventId) {
		jdbcClient.sql("delete from ai_session_event where session_id = :sessionId and id = :eventId")
				.param("sessionId", sessionId)
				.param("eventId", eventId)
				.update();
	}
}
