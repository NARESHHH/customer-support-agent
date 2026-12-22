package com.customersupport.agent.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class JwtConfigurationTest {

	private final JwtConfiguration configuration = new JwtConfiguration();

	@Test
	void rejectsSigningSecretsShorterThanThirtyTwoBytes() {
		assertThatThrownBy(() -> configuration.jwtSecretKey("short"))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("at least 32 bytes");
	}

	@Test
	void acceptsPlaceholderSecretWithAtLeastThirtyTwoBytes() {
		assertThat(configuration.jwtSecretKey("test-key-placeholder-replace-me-0123456789").getAlgorithm())
				.isEqualTo("HmacSHA256");
	}
}
