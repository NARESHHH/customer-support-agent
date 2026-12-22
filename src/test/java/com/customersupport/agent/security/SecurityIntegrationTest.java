package com.customersupport.agent.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.customersupport.agent.StubAiTestConfiguration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {
		"support.security.jwt.secret=test-integration-jwt-secret-replace-me-0123456789",
		"support.rate-limit.requests-per-minute=1000",
		"support.kb.ingest-on-startup=false",
		"support.cache.enabled=false",
		"spring.docker.compose.enabled=false",
		"spring.autoconfigure.exclude="
				+ "org.springframework.ai.model.ollama.autoconfigure.OllamaApiAutoConfiguration,"
				+ "org.springframework.ai.model.ollama.autoconfigure.OllamaChatAutoConfiguration,"
				+ "org.springframework.ai.model.ollama.autoconfigure.OllamaEmbeddingAutoConfiguration,"
				+ "org.springframework.ai.model.ollama.autoconfigure.OllamaDecisionAutoConfiguration"
})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
@Import(StubAiTestConfiguration.class)
@ActiveProfiles("dev")
class SecurityIntegrationTest {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("pgvector/pgvector:pg17");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private JwtEncoder jwtEncoder;

	@Autowired
	private JwtDecoder jwtDecoder;

	@Value("${support.demo.password}")
	private String demoPassword;

	@Value("${support.security.jwt.issuer}")
	private String issuer;

	private final JsonMapper jsonMapper = JsonMapper.builder().build();

	@BeforeEach
	void clearSessionsAndEnableDemoUsers() {
		jdbcClient.sql("delete from ai_session").update();
		jdbcClient.sql("update app_users set enabled = true").update();
	}

	@Test
	void issuesJwtAndAllowsCustomerChat() throws Exception {
		var result = mockMvc.perform(post("/api/v1/auth/token")
						.contentType(MediaType.APPLICATION_JSON)
						.content(credentials("avery", demoPassword)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.tokenType").value("Bearer"))
				.andExpect(jsonPath("$.expiresIn").value(900))
				.andReturn();
		var issuedJwt = readJwt(result);
		var decoded = jwtDecoder.decode(issuedJwt);

		assertThat(decoded.getClaimAsString("iss")).isEqualTo(issuer);
		assertThat(decoded.getSubject()).isEqualTo("avery");
		assertThat(decoded.getClaimAsString("account_id")).isEqualTo("ACC-1001");
		assertThat(decoded.getClaimAsStringList("roles")).containsExactly("CUSTOMER");
		assertThat(decoded.getIssuedAt()).isNotNull();
		assertThat(decoded.getExpiresAt()).isAfter(Instant.now());

		mockMvc.perform(post("/api/v1/chat")
						.header("Authorization", "Bearer " + issuedJwt)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"message":"Hello"}
								"""))
				.andExpect(status().isOk());
	}

	@Test
	void rejectsBadAndDisabledCredentialsWithTheSameProblemDetail() throws Exception {
		var badCredentials = mockMvc.perform(post("/api/v1/auth/token")
						.contentType(MediaType.APPLICATION_JSON)
						.content(credentials("avery", "incorrect-replace-me")))
				.andExpect(status().isUnauthorized())
				.andReturn();
		jdbcClient.sql("update app_users set enabled = false where username = 'jordan'").update();
		var disabledUser = mockMvc.perform(post("/api/v1/auth/token")
						.contentType(MediaType.APPLICATION_JSON)
						.content(credentials("jordan", demoPassword)))
				.andExpect(status().isUnauthorized())
				.andReturn();

		assertThat(problemDetail(badCredentials)).isEqualTo(problemDetail(disabledUser));
		assertThat(problemDetail(badCredentials)).isEqualTo("Invalid username or password.");
	}

	@Test
	void requiresValidUnexpiredJwtAndEnforcesAdminRole() throws Exception {
		mockMvc.perform(post("/api/v1/chat")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"message\":\"Hello\"}"))
				.andExpect(status().isUnauthorized());

		var expiredJwt = signedJwt("avery", "ACC-1001", List.of("CUSTOMER"), Instant.now().minusSeconds(120),
				Instant.now().minusSeconds(60));
		mockMvc.perform(post("/api/v1/chat")
						.header("Authorization", "Bearer " + expiredJwt)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"message\":\"Hello\"}"))
				.andExpect(status().isUnauthorized());

		var customerJwt = JwtTestSupport.token(mockMvc, "avery", demoPassword);
		int signatureStart = customerJwt.lastIndexOf('.') + 1;
		var signature = customerJwt.substring(signatureStart);
		var tamperedJwt = customerJwt.substring(0, signatureStart)
				+ (signature.startsWith("A") ? "B" : "A")
				+ signature.substring(1);
		mockMvc.perform(post("/api/v1/chat")
						.header("Authorization", "Bearer " + tamperedJwt)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"message\":\"Hello\"}"))
				.andExpect(status().isUnauthorized());

		mockMvc.perform(delete("/api/v1/admin/cache")
						.header("Authorization", "Bearer " + customerJwt))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.status").value(403));

		var adminJwt = JwtTestSupport.token(mockMvc, "admin", demoPassword);
		mockMvc.perform(delete("/api/v1/admin/cache")
						.header("Authorization", "Bearer " + adminJwt))
				.andExpect(status().isOk());
	}

	@Test
	void hidesConversationsFromOtherCustomersAndListsOnlyOwnedSessions() throws Exception {
		var averyJwt = JwtTestSupport.token(mockMvc, "avery", demoPassword);
		var jordanJwt = JwtTestSupport.token(mockMvc, "jordan", demoPassword);
		var averyConversation = UUID.randomUUID().toString();
		var jordanConversation = UUID.randomUUID().toString();

		chat(averyJwt, averyConversation);
		chat(jordanJwt, jordanConversation);

		mockMvc.perform(post("/api/v1/chat")
						.header("Authorization", "Bearer " + jordanJwt)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"Try to continue another customer's conversation"}
								""".formatted(averyConversation)))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.detail").value("Conversation not found"));

		mockMvc.perform(delete("/api/v1/chat/" + averyConversation)
						.header("Authorization", "Bearer " + jordanJwt))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.detail").value("Conversation not found"));

		mockMvc.perform(get("/api/v1/chat").header("Authorization", "Bearer " + averyJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].conversationId").value(averyConversation));
		mockMvc.perform(get("/api/v1/chat").header("Authorization", "Bearer " + jordanJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].conversationId").value(jordanConversation));
	}

	private void chat(String token, String conversationId) throws Exception {
		mockMvc.perform(post("/api/v1/chat")
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"conversationId":"%s","message":"Hello"}
								""".formatted(conversationId)))
				.andExpect(status().isOk());
	}

	private String readJwt(MvcResult result) throws Exception {
		return jsonMapper.readTree(result.getResponse().getContentAsString())
				.get("accessToken").asString();
	}

	private String signedJwt(
			String subject,
			String accountId,
			List<String> roles,
			Instant issuedAt,
			Instant expiresAt) {
		var claims = JwtClaimsSet.builder()
				.issuer(issuer)
				.subject(subject)
				.issuedAt(issuedAt)
				.expiresAt(expiresAt)
				.claim("account_id", accountId)
				.claim("roles", roles)
				.build();
		return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
				.getTokenValue();
	}

	private String credentials(String username, String password) throws Exception {
		return jsonMapper.writeValueAsString(Map.of("username", username, "password", password));
	}

	private String problemDetail(MvcResult result) throws Exception {
		return jsonMapper.readTree(result.getResponse().getContentAsString())
				.get("detail").asString();
	}
}
