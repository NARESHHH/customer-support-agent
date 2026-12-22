# Customer Support Agent

This is a Spring AI learning project for a telecom and internet customer-support agent. It uses local Ollama models, Spring AI advisors and tools, PostgreSQL-backed Spring AI sessions, and retrieval-augmented generation (RAG) over a pgvector knowledge base.

The project folder is `customer-support-agent`; run the commands below from that directory.

This repository is a runnable learning example with synthetic account data. Do not load real customer, payment-card, or identity data without adding the required privacy, identity, authorization, audit, and operational controls for your organization.

## Architecture

```mermaid
flowchart LR
    Client -->|X-API-Key| Security[Stateless security and token bucket]
    Security --> Controller[ChatController]
    Controller --> Agent[SupportAgentService]
    Agent --> ChatClient[Spring AI ChatClient]
    ChatClient --> Advisors[Guardrail → session turn/memory → semantic cache → RAG → logger]
    Advisors -->|prompt and retrieved context| Ollama[Local Ollama chat model]
    Ollama <-->|function calls| Tools[CustomerSupportTools]
    Tools --> Repositories[JdbcClient support repositories]
    Repositories --> Postgres[(PostgreSQL)]
    Advisors -->|similarity search| VectorStore[PgVector VectorStore]
    VectorStore <-->|nomic-embed-text embeddings| OllamaEmbedding[Local Ollama embedding model]
    VectorStore --> Postgres
    Memory[SessionService and JdbcSessionRepository] --> Postgres
    ChatClient -->|stream tokens| Controller
    Ollama -->|stream tokens| ChatClient
    Ingestor[KnowledgeBaseIngestor] -->|split, hash, embed| VectorStore
    Ingestor --> Postgres
```

### Spring AI concepts map

| Concept | Class or configuration in this project |
| --- | --- |
| Chat client and default advisors | `config/AiConfig` |
| Portable model abstraction | `spring.ai.model.chat`; switching providers means changing the starter and provider properties |
| Local chat and embedding models | Ollama starter and `application.yaml` |
| Advisor chain and input safety | `agent/GuardrailAdvisor` |
| Persistent conversation memory | `SessionAdvisors`, `SessionService`, JDBC Session repository |
| Retrieval-augmented generation | `QuestionAnswerAdvisor`, `KnowledgeBaseIngestor`, `VectorStore` |
| Function/tool calling | `tools/CustomerSupportTools` and Spring AI `@Tool` |
| Vector persistence | `spring-ai-starter-vector-store-pgvector` |
| Observations and traces | Spring AI observations, Micrometer, Boot OpenTelemetry starter |
| Request guard and resilience | API-key/rate-limit filters plus a fair semaphore in `SupportAgentService` that caps concurrent model calls (fails fast with 503) |

## Semantic cache and data retention

The pgvector semantic cache stores only first-turn answers grounded by retrieved knowledge-base documents and not produced using support tools; follow-ups, redacted inputs, and ungrounded answers bypass storage. Cache entries expire after 24 hours and are purged every 10 minutes; sessions have an absolute 30-day TTL from their first message, are purged hourly, and can be deleted with `DELETE /api/v1/chat/{conversationId}`. Prometheus exposes cache outcomes as `support_semantic_cache_total`; the old `spring_ai_chat_memory` table is unused legacy schema and existing conversations are not migrated.

## Requirements

- Java 21 (Temurin recommended)
- Docker with Compose support for PostgreSQL and Testcontainers
- Homebrew and Ollama
- Maven Wrapper (`./mvnw`); a separately installed Maven is not needed

Spring Boot is pinned at **4.2.0** and Spring AI at **2.1.0**, as supplied by Spring Initializr. Chat uses `qwen2.5:7b`; embeddings use `nomic-embed-text`, which returns the 768 dimensions configured by the pgvector schema.

## Run locally

1. Install Ollama and fetch the models:

   ```bash
   brew install ollama
   brew services start ollama
   ollama pull qwen2.5:7b
   ollama pull nomic-embed-text
   ollama list
   ```

   Ollama runs natively on macOS and uses Apple Silicon acceleration; it is intentionally not placed in Docker. Stop it when you are done with `brew services stop ollama`.

2. Set the local API key and start the app:

   ```bash
   export SUPPORT_API_KEYS=dev-key
   ./mvnw -Dspring-boot.run.profiles=dev spring-boot:run
   ```

   Spring Boot's Docker Compose integration is on the classpath for local runs (it is excluded from the packaged jar) but disabled by default; the `dev` profile enables it and points it at `compose-dev.yaml`, which contains only PostgreSQL, so it cannot start a second copy of the app. Its default host port is `5433` to avoid a local PostgreSQL service on `5432`; override it with `DB_PORT` if needed. Connect inside the database container with `psql -U support -d support_agent`; from the host use `psql -h localhost -p 5433 -U support -d support_agent` or `postgresql://support:support@localhost:5433/support_agent`. Flyway creates the schema and seeds synthetic support rows; the KB is ingested with Ollama on startup.

   To start only the database manually, run `docker compose -f compose-dev.yaml up -d` and then the Maven command above.

3. Example chat request:

   ```bash
   curl -sS http://localhost:8080/api/v1/chat \
     -H 'Content-Type: application/json' \
     -H 'X-API-Key: dev-key' \
     -d '{"message":"Can you check the current outage status for ZIP code 98101?"}'
   ```

   The response includes an answer, a generated conversation ID, and token usage when the provider reports it. Continue the same conversation by sending that ID:

   ```bash
   curl -sS http://localhost:8080/api/v1/chat \
     -H 'Content-Type: application/json' \
     -H 'X-API-Key: dev-key' \
     -d '{"conversationId":"00000000-0000-0000-0000-000000000001","message":"What should I try while the outage is being repaired?"}'
   ```

   Stream a response:

   ```bash
   curl -N http://localhost:8080/api/v1/chat/stream \
     -H 'Content-Type: application/json' \
     -H 'X-API-Key: dev-key' \
     -d '{"message":"How do I reconnect my gateway?"}'
   ```

   Ingest or refresh changed KB files (requires the configured Ollama embedding model):

   ```bash
   curl -X POST http://localhost:8080/api/v1/admin/kb/ingest \
     -H 'X-API-Key: dev-key'
   ```

## Run with Docker Compose

The Compose file keeps the app behind the `prod` profile. Start Ollama on the host, then configure the database password and API key in the process environment (do not commit an `.env` file):

```bash
export DB_PASSWORD='use-a-local-secret-manager'
export SUPPORT_API_KEYS='replace-with-a-long-random-key'
docker compose --profile prod up --build
```

The app connects to native host Ollama at `host.docker.internal:11434`. Use managed secrets and a least-privilege PostgreSQL role in a real deployment.

`compose.yaml` exposes PostgreSQL and starts the app only when `--profile prod` is selected. The development run uses the separate, database-only `compose-dev.yaml`.

## Tests

Run the standard build:

```bash
./mvnw verify
```

Unit and MVC tests use stubs/mocks. The default test suite does not contact an Ollama server. `AgentIntegrationTest` uses `pgvector/pgvector:pg17` through Testcontainers to verify Flyway, repositories, idempotent KB ingestion, and the full chat/memory path with deterministic fake AI models; it is skipped when Docker is unavailable.

The opt-in live test checks a local chat response and a 768-dimensional embedding:

```bash
SUPPORT_LIVE_OLLAMA=true ./mvnw -Dtest=LiveOllamaTest test
```

## Observability and data safety

- `/actuator/health`, `/actuator/info`, and `/actuator/prometheus` are available without an API key. Actuator details are not returned.
- Spring AI model, client, vector-store, and tool observations are enabled; prompt/completion/tool content logging is off by default. `SimpleLoggerAdvisor` logs only fixed, non-content labels. Do not enable content logging in production without an approved data-handling review.
- The Boot OpenTelemetry starter provides tracing/export integration. Set standard OpenTelemetry environment variables such as `OTEL_EXPORTER_OTLP_ENDPOINT` when an OTLP collector is available.
- Security uses stateless API-key authentication on `/api/**` and an in-memory per-key token bucket. `dev-key` exists only in `application-dev.yaml` and is overridden by `SUPPORT_API_KEYS`; configure strong external keys in production.
- The guardrail blocks common prompt-injection requests and masks credit-card-like values and SSNs before input reaches the model and memory. This is a demonstration control, not a complete privacy or prompt-injection defense.

## Configuration reference

| Setting | Default / environment variable | Purpose |
| --- | --- | --- |
| `spring.ai.model.chat` | `ollama` | Chat provider |
| `spring.ai.model.embedding` | `ollama` | Embedding provider |
| `OLLAMA_BASE_URL` | `http://localhost:11434` | Ollama API address |
| `SUPPORT_OLLAMA_MODEL` | `qwen2.5:7b` | Local chat model |
| `spring.ai.ollama.embedding.model` | `nomic-embed-text` | Local embedding model; 768 dimensions |
| `spring.ai.ollama.init.pull-model-strategy` | `never` | Prevents implicit model downloads during startup |
| `support.memory.max-messages` | `20` | Recent session events included in chat history |
| `spring.ai.session.time-to-live` | `P30D` | Absolute session lifetime from creation |
| `support.memory.cleanup-interval` | `PT1H` | Session expiry cleanup interval |
| `support.rag.top-k` | `4` | Maximum KB documents retrieved per question |
| `support.rag.similarity-threshold` | `0.65` | Minimum vector similarity |
| `support.kb.location` | `classpath:kb/` | Markdown knowledge-base resource directory |
| `support.kb.ingest-on-startup` | `false` (true in dev/prod) | Ingest changed KB resources after startup |
| `support.rate-limit.requests-per-minute` | `30` | Per-API-key token-bucket capacity and refill rate |
| `SUPPORT_API_KEYS` | Empty outside dev | Comma-separated API keys |
| `support.input.max-length` | `4000` | Runtime maximum chat input length |
| `support.ai.timeout` | `120s` | Synchronous model deadline and stream timeout |
| `support.ai.max-concurrent-requests` | `8` | Concurrent model-call limit |
| `DB_HOST`, `DB_PORT`, `DB_NAME` | `localhost`, `5433` in dev, `support_agent` | Local PostgreSQL connection |
| `DB_USER` | `support` | Local database username |
| `DB_PASSWORD` | `support` in dev; required for production Compose | Database password |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | Unset | Optional OpenTelemetry collector endpoint |
