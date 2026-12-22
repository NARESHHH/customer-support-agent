package com.customersupport.agent.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.ai.google.genai.embedding.GoogleGenAiEmbeddingConnectionDetails;
import org.springframework.ai.model.google.genai.autoconfigure.embedding.GoogleGenAiEmbeddingConnectionAutoConfiguration;
import org.springframework.ai.model.google.genai.autoconfigure.embedding.GoogleGenAiEmbeddingConnectionProperties;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

class GeminiApiKeyValidatorTest {

	@Test
	void rejectsMissingGeminiApiKeyWithClearMessage() {
		new ApplicationContextRunner()
				.withInitializer(context -> context.getEnvironment().setActiveProfiles("gemini"))
				.withUserConfiguration(GeminiApiKeyValidator.class)
				.withPropertyValues(
						"spring.ai.google.genai.api-key=",
						"spring.ai.google.genai.embedding.api-key=")
				.run(context -> {
					assertThat(context).hasFailed();
					assertThat(context.getStartupFailure())
							.hasRootCauseMessage("GOOGLE_API_KEY must be set when the gemini profile is active.");
				});
	}

	@Test
	void bindsEmbeddingApiKeyToTheConnectionProperties() {
		new ApplicationContextRunner()
				.withUserConfiguration(EmbeddingConnectionPropertiesConfiguration.class)
				.withPropertyValues("spring.ai.google.genai.embedding.api-key=test-key-replace-me")
				.run(context -> assertThat(context.getBean(GoogleGenAiEmbeddingConnectionProperties.class).getApiKey())
						.isEqualTo("test-key-replace-me"));
	}

	@Test
	void apiKeySelectsGoogleGenAiDeveloperApiConnectionMode() {
		new ApplicationContextRunner()
				.withConfiguration(AutoConfigurations.of(GoogleGenAiEmbeddingConnectionAutoConfiguration.class))
				.withPropertyValues("spring.ai.google.genai.embedding.api-key=test-key-replace-me")
				.run(context -> assertThat(context.getBean(GoogleGenAiEmbeddingConnectionDetails.class).getApiKey())
						.isEqualTo("test-key-replace-me"));
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(GoogleGenAiEmbeddingConnectionProperties.class)
	static class EmbeddingConnectionPropertiesConfiguration {
	}
}
