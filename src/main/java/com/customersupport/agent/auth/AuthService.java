package com.customersupport.agent.auth;

import com.customersupport.agent.api.TokenResponse;
import com.customersupport.agent.config.SupportProperties;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

	private final AppUserRepository appUserRepository;
	private final PasswordEncoder passwordEncoder;
	private final JwtEncoder jwtEncoder;
	private final SupportProperties properties;
	private final String dummyPasswordHash;

	public AuthService(
			AppUserRepository appUserRepository,
			PasswordEncoder passwordEncoder,
			JwtEncoder jwtEncoder,
			SupportProperties properties) {
		this.appUserRepository = appUserRepository;
		this.passwordEncoder = passwordEncoder;
		this.jwtEncoder = jwtEncoder;
		this.properties = properties;
		this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
	}

	public TokenResponse authenticate(String username, String password) {
		if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
			passwordEncoder.matches("", dummyPasswordHash);
			throw new InvalidCredentialsException();
		}
		var user = appUserRepository.findByUsername(username).orElse(null);
		var passwordHash = user == null ? dummyPasswordHash : user.passwordHash();
		var passwordMatches = passwordEncoder.matches(password, passwordHash);
		if (user == null || !user.enabled() || !passwordMatches) {
			throw new InvalidCredentialsException();
		}

		var now = Instant.now();
		var expiresAt = now.plus(properties.security().jwt().ttl());
		var claims = JwtClaimsSet.builder()
				.issuer(properties.security().jwt().issuer())
				.subject(user.username())
				.issuedAt(now)
				.expiresAt(expiresAt)
				.claim("roles", List.of(user.role()))
				.claims(claimMap -> {
					if (user.accountId() != null) {
						claimMap.put("account_id", user.accountId());
					}
				})
				.build();
		var header = JwsHeader.with(MacAlgorithm.HS256).build();
		var token = jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
		return new TokenResponse(token, "Bearer", properties.security().jwt().ttl().toSeconds());
	}
}
