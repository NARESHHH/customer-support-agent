package com.customersupport.agent.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.customersupport.agent.RedisTestContainerConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.text.GoogleGenAiTextEmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(properties = {
		"support.security.jwt.secret=test-gemini-context-secret-replace-me-0123456789",
		"support.kb.ingest-on-startup=false",
		"support.cache.enabled=false",
		"spring.docker.compose.enabled=false"
})
@Testcontainers(disabledWithoutDocker = true)
@Import(RedisTestContainerConfiguration.class)
@ActiveProfiles("gemini")
class GeminiProfileContextTest {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("pgvector/pgvector:pg17");

	@DynamicPropertySource
	static void geminiKeys(DynamicPropertyRegistry registry) {
		registry.add("spring.ai.google.genai.api-key", () -> "test-key-replace-me");
		registry.add("spring.ai.google.genai.embedding.api-key", () -> "test-key-replace-me");
	}

	@Autowired
	private ChatModel chatModel;

	@Autowired
	private GoogleGenAiTextEmbeddingModel embeddingModel;

	@Test
	void createsGoogleModelsWithoutCallingTheRemoteApi() {
		assertThat(chatModel).isInstanceOf(GoogleGenAiChatModel.class);
		assertThat(embeddingModel).isInstanceOf(GoogleGenAiTextEmbeddingModel.class);
		assertThat(embeddingModel.options.getDimensions()).isEqualTo(768);
	}
}
