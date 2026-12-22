package com.customersupport.agent.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
@Profile("dev")
public class DevUserSeeder implements ApplicationRunner {

	private final JdbcClient jdbcClient;
	private final PasswordEncoder passwordEncoder;
	private final String demoPassword;

	public DevUserSeeder(
			JdbcClient jdbcClient,
			PasswordEncoder passwordEncoder,
			@Value("${support.demo.password}") String demoPassword) {
		this.jdbcClient = jdbcClient;
		this.passwordEncoder = passwordEncoder;
		this.demoPassword = demoPassword;
	}

	@Override
	public void run(ApplicationArguments args) {
		if (demoPassword.isBlank()) {
			throw new IllegalStateException("support.demo.password must not be blank.");
		}
		var passwordHash = passwordEncoder.encode(demoPassword);
		seed("avery", "ACC-1001", "CUSTOMER", passwordHash);
		seed("jordan", "ACC-1002", "CUSTOMER", passwordHash);
		seed("riley", "ACC-1003", "CUSTOMER", passwordHash);
		seed("sam", "ACC-1004", "CUSTOMER", passwordHash);
		seed("admin", null, "ADMIN", passwordHash);
	}

	private void seed(String username, String accountId, String role, String passwordHash) {
		jdbcClient.sql("""
						insert into app_users (username, password_hash, account_id, "role", enabled)
						values (:username, :passwordHash, :accountId, :role, true)
						on conflict (username) do update set
							password_hash = excluded.password_hash,
							account_id = excluded.account_id,
							"role" = excluded."role",
							enabled = true
						""")
				.param("username", username)
				.param("passwordHash", passwordHash)
				.param("accountId", accountId)
				.param("role", role)
				.update();
	}
}
