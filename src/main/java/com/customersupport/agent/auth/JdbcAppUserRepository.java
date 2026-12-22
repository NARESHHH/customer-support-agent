package com.customersupport.agent.auth;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAppUserRepository implements AppUserRepository {

	private final JdbcClient jdbcClient;

	public JdbcAppUserRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	@Override
	public Optional<AppUser> findByUsername(String username) {
		return jdbcClient.sql("""
						select username, password_hash, account_id, "role", enabled
						from app_users
						where username = :username
						""")
				.param("username", username)
				.query((resultSet, rowNumber) -> new AppUser(
						resultSet.getString("username"),
						resultSet.getString("password_hash"),
						resultSet.getString("account_id"),
						resultSet.getString("role"),
						resultSet.getBoolean("enabled")))
				.optional();
	}
}
