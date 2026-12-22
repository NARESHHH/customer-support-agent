# Build and test commands

Project folder: `customer-support-agent`.

- `./mvnw verify` — compile, run unit/web tests and the PostgreSQL Testcontainers integration suite.
- `./mvnw -Dtest=GuardrailAdvisorTest test` — run one focused unit test.
- `./mvnw -Dtest=ChatControllerTest test` — run the secured MVC slice.
- `./mvnw -Dtest=AgentIntegrationTest test` — run the PostgreSQL-backed integration tests.
- `./mvnw -Dspring-boot.run.profiles=dev spring-boot:run` — start local PostgreSQL using Docker Compose and run the app with the development profile.
- `SUPPORT_LIVE_OLLAMA=true ./mvnw -Dtest=LiveOllamaTest test` — opt in to local Ollama chat and embedding checks.
- `brew services stop ollama` — stop the native local model service when finished.

Install and pull the local models before running the app: `brew install ollama`, `brew services start ollama`, `ollama pull qwen2.5:7b`, and `ollama pull nomic-embed-text`. The application does not pull models at startup. The default `./mvnw verify` suite uses fake AI models and does not contact the Ollama server. Testcontainers is skipped automatically when Docker is unavailable.

The semantic cache stores only first-turn answers grounded by retrieved KB documents; entries expire after 24 hours and are purged every 10 minutes, while Spring AI sessions have an absolute 30-day TTL from their first message and are purged hourly. `DELETE /api/v1/chat/{conversationId}` removes one session; the old `spring_ai_chat_memory` table is unused legacy schema.
