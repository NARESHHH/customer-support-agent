package com.customersupport.agent.loadtest;

import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
@Profile("loadtest")
public class LoadTestUserSeeder implements ApplicationRunner {

	private static final String[] ACCOUNT_IDS = {"ACC-1001", "ACC-1002", "ACC-1003", "ACC-1004"};

	private final JdbcClient jdbcClient;
	private final PasswordEncoder passwordEncoder;
	private final String demoPassword;

	public LoadTestUserSeeder(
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
		String passwordHash = passwordEncoder.encode(demoPassword);
		for (int index = 1; index <= 200; index++) {
			String username = String.format(Locale.ROOT, "loadtest-user-%03d", index);
			String accountId = ACCOUNT_IDS[(index - 1) % ACCOUNT_IDS.length];
			jdbcClient.sql("""
							insert into app_users (username, password_hash, account_id, "role", enabled)
							values (:username, :passwordHash, :accountId, 'CUSTOMER', true)
							on conflict (username) do update set
								password_hash = excluded.password_hash,
								account_id = excluded.account_id,
								"role" = excluded."role",
								enabled = true
							""")
					.param("username", username)
					.param("passwordHash", passwordHash)
					.param("accountId", accountId)
					.update();
		}
	}
}
