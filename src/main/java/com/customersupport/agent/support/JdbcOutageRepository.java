package com.customersupport.agent.support;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcOutageRepository implements OutageRepository {

	private final JdbcClient jdbcClient;

	public JdbcOutageRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	@Override
	public List<Outage> findOpenByZipCode(String zipCode) {
		return jdbcClient.sql("""
						select outage_id, zip_code, summary, status, estimated_resolution
						from outages
						where zip_code = :zipCode and status = 'OPEN'
						order by estimated_resolution
						""")
				.param("zipCode", zipCode)
				.query((resultSet, rowNumber) -> new Outage(
						resultSet.getString("outage_id"),
						resultSet.getString("zip_code"),
						resultSet.getString("summary"),
						resultSet.getString("status"),
						resultSet.getTimestamp("estimated_resolution").toLocalDateTime()))
				.list();
	}
}
