package com.customersupport.agent.support;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAccountRepository implements AccountRepository {

	private final JdbcClient jdbcClient;

	public JdbcAccountRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	@Override
	public Optional<Account> findById(String accountId) {
		return jdbcClient.sql("""
						select account_id, customer_name, plan_name, service_status, zip_code
						from accounts
						where account_id = :accountId
						""")
				.param("accountId", accountId)
				.query((resultSet, rowNumber) -> new Account(
						resultSet.getString("account_id"),
						resultSet.getString("customer_name"),
						resultSet.getString("plan_name"),
						resultSet.getString("service_status"),
						resultSet.getString("zip_code")))
				.optional();
	}
}
