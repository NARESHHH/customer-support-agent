package com.customersupport.agent.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.customersupport.agent.tools.CustomerIdentity;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(properties = {
		"support.kb.ingest-on-startup=false",
		"spring.docker.compose.enabled=false"
})
@Testcontainers(disabledWithoutDocker = true)
@Import(com.customersupport.agent.RedisTestContainerConfiguration.class)
@ActiveProfiles("dev")
@EnabledIfEnvironmentVariable(named = "SUPPORT_LIVE_OLLAMA", matches = "true")
class LiveOllamaTest {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("pgvector/pgvector:pg17");

	@Autowired
	private SupportAgentService supportAgentService;

	@Autowired
	private EmbeddingModel embeddingModel;

	@Test
	void chatsAndEmbedsThroughTheLocalOllamaModels() {
		var result = supportAgentService.chat(
				new CustomerIdentity("avery", "ACC-1001", UUID.randomUUID().toString()),
				"Reply with one short greeting.");
		var embedding = embeddingModel.embed("A short local embedding check");

		assertThat(result.answer()).isNotBlank();
		assertThat(embedding).hasSize(768);
	}
}
