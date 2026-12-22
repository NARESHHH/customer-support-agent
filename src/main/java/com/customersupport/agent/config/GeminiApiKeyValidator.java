package com.customersupport.agent.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("gemini")
public class GeminiApiKeyValidator {

	public GeminiApiKeyValidator(
			@Value("${spring.ai.google.genai.api-key:}") String chatApiKey,
			@Value("${spring.ai.google.genai.embedding.api-key:}") String embeddingApiKey) {
		if (chatApiKey.isBlank() || embeddingApiKey.isBlank()) {
			throw new IllegalStateException("GOOGLE_API_KEY must be set when the gemini profile is active.");
		}
	}
}
