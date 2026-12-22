# Customer Support Agent

This is a Spring AI learning project for a telecom and internet customer-support agent. Local development uses Ollama; production uses Gemini through Spring AI's Google GenAI provider. The application uses PostgreSQL-backed sessions and pgvector retrieval, Redis-backed shared limits and token budgets, and resilient model execution.

The project folder is `customer-support-agent`; run the commands below from that directory.

This repository is a runnable learning example with synthetic account data. Do not load real customer, payment-card, or identity data without adding the required privacy, identity, authorization, audit, and operational controls for your organization.

## Architecture

```mermaid
flowchart LR
    Client -->|credentials or Bearer JWT| Security[JWT resource server and subject/IP rate limit]
    Security --> Controller[API controllers]
    Controller --> Agent[SupportAgentService]
    Agent --> Router[ConversationRouter<br/>structured route, timeout and confidence checks]
    Router -->|BILLING, OUTAGE, TECHNICAL or GENERAL| Registry[SpecialistRegistry]
    Router -->|HUMAN| Handoff[SupportAgentService handoff path]
    Handoff --> Escalation[EscalationService]
    Registry --> Specialist[Scoped specialist ChatClient]
    Specialist --> Advisors[Guardrail → session turn/memory → scoped semantic cache → RAG → logger]
    Advisors -->|prompt and retrieved context| Resilience[Primary, fallback, circuit breaker]
    Resilience --> Ollama[Ollama in dev or Gemini in production]
    Ollama <-->|function calls| Tools[CustomerSupportTools]
    Tools --> TicketWorkflow[TicketWorkflowService]
    Tools --> Escalation
    Tools --> Repositories[JdbcClient support repositories]
    Repositories --> Postgres[(PostgreSQL)]
    TicketWorkflow --> Postgres
    Escalation --> Postgres
    Admin[ADMIN escalation endpoints] --> Escalation
    Audit[AuditingToolCallback] --> Postgres
    Advisors -->|similarity search| VectorStore[PgVector VectorStore]
    VectorStore <-->|configured embeddings| Embeddings[Ollama in dev or Gemini in production]
    VectorStore --> Postgres
    Memory[SessionService and JdbcSessionRepository] --> Postgres
    Security --> Redis[(Redis rate limits and token budgets)]
    Specialist -->|stream tokens| Controller
    Ollama -->|stream tokens| Specialist
    Ingestor[KnowledgeBaseIngestor] -->|split, hash, embed| VectorStore
    Ingestor --> Postgres
```

The router sees the latest message and up to six recent user/assistant events. It uses a dedicated no-tools, no-advisors client and routes low-confidence, malformed, timed-out, or failed decisions to `GENERAL`. Each specialist gets the shared system prompt plus its fixed specialist prompt, the common advisor chain, a tool subset, and a distinct semantic-cache identity. `HUMAN` is a routing outcome, not a model client: the service opens or reuses one OPEN escalation per conversation, appends the customer message and handoff reply to session history, and returns a `HUMAN_HANDOFF` pending action. Administrators list escalations with `GET /api/v1/admin/escalations?status=OPEN` (or `RESOLVED`) and resolve one with `POST /api/v1/admin/escalations/{id}/resolve`.

### Spring AI concepts map

| Concept | Class or configuration in this project |
| --- | --- |
| Specialist chat clients and scoped tools | `routing/SpecialistRegistry` |
| Message routing and structured decisions | `routing/ConversationRouter` |
| Portable model abstraction | `spring.ai.model.chat` and `spring.ai.model.embedding`; provider profiles select Ollama or Google GenAI |
| Development and production models | Ollama by default; Gemini from `application-gemini.yaml` |
| Advisor chain and input safety | `agent/GuardrailAdvisor` |
| Persistent conversation memory | `SessionAdvisors`, `SessionService`, JDBC Session repository |
| Retrieval-augmented generation | `QuestionAnswerAdvisor`, `KnowledgeBaseIngestor`, `VectorStore` |
| Function/tool calling | `tools/CustomerSupportTools` and Spring AI `@Tool` |
| Human escalation workflow | `escalation/EscalationService`, migration V10, and ADMIN endpoints |
| Vector persistence | `spring-ai-starter-vector-store-pgvector` |
| Observations and traces | Spring AI observations, Micrometer, Boot OpenTelemetry starter |
| Request guard and resilience | JWT resource-server security, Redis subject/IP limits and token budgets, a fair semaphore, fallback routing, and a circuit breaker |

## Authentication and safe writes

The API uses self-issued HS256 access tokens. Exchange a username and password at `POST /api/v1/auth/token`, then send the returned token as `Authorization: Bearer <accessToken>`. Tokens include an issuer, subject, optional account ID, role list, issue time, and 15-minute expiry. The resource server validates the issuer, signature, and timestamps. Customers can access customer routes; `/api/v1/admin/**` requires the `ADMIN` role. Authentication and authorization errors use ProblemDetail JSON.

The `dev` profile is not active by default. It seeds `avery` → `ACC-1001`, `jordan` → `ACC-1002`, `riley` → `ACC-1003`, and `sam` → `ACC-1004` as customers, plus `admin` as an administrator without an account. Their shared password comes from `SUPPORT_DEMO_PASSWORD`; its development fallback is the obvious placeholder `demo-password-replace-me`. The seeder is not active in production. Production startup requires `SUPPORT_JWT_SECRET` with at least 32 UTF-8 bytes; provide it through an approved secret manager and do not commit it. The development signing key is an intentionally insecure placeholder and must never be used in production. The former shared API-key authentication has been removed. Gemini profiles also require `GOOGLE_API_KEY`; startup fails clearly if it is absent.

The controller passes authenticated customer identity to tools through `ToolContext`; the model cannot select an account ID. Session metadata records its owner, and chat, stream, and delete requests conceal conversations belonging to another user with a 404. `GET /api/v1/chat` lists only the caller's sessions.

The model can only prepare ticket drafts. A chat response includes `pendingActions` with the draft ID, and the client must call `POST /api/v1/tickets/drafts/{draftId}/confirm` to create the ticket. Confirmation is transactional and idempotent; expired drafts return 410. `GET /api/v1/tickets` returns tickets for the signed-in customer's account. Tool calls are recorded in `tool_audit_log`.

Messages routed to a person, or specialist tool calls that request a person, create or reuse an OPEN escalation and return a `HUMAN_HANDOFF` action with an escalation ID and short reference. The fixed handoff reply is also saved in the conversation. Administrators can list up to 100 newest OPEN or RESOLVED escalations and resolve them idempotently through `/api/v1/admin/escalations`; customer tokens receive 403.

## Semantic cache and data retention

The pgvector semantic cache stores only first-turn answers grounded by retrieved knowledge-base documents and not produced using support tools; follow-ups, redacted inputs, and ungrounded answers bypass storage. Its identity includes the configured chat and embedding model IDs, specialist name, and full specialist system prompt, so entries cannot cross specialist or model scopes. Cache entries expire after 24 hours and are purged every 10 minutes. Spring AI sessions have an absolute 30-day TTL from their first message and are purged hourly. Tool-audit rows are retained for 90 days by default; expired ticket drafts are removed after seven additional days. `DELETE /api/v1/chat/{conversationId}` deletes an owned session. Prometheus exposes cache outcomes as `support_semantic_cache_total`, route counts as `support_ai_route_total`, router decisions/fallbacks/latency as `support_router_decision_total`, `support_router_fallback_total`, and `support_router_latency`, and the primary circuit state as `support_ai_circuit_state`. The old `spring_ai_chat_memory` table is unused legacy schema and existing conversations are not migrated.

## Requirements

- Java 21 (Temurin recommended)
- Docker with Compose support for PostgreSQL and Redis, and for Testcontainers
- Ollama for local development only
- Maven Wrapper (`./mvnw`); a separately installed Maven is not needed

Spring Boot is pinned at **4.2.0** and Spring AI at **2.1.0**. The default local models are `qwen2.5:7b` and `nomic-embed-text`; the latter returns the 768 dimensions configured by the pgvector schema. The Gemini profile uses `gemini-2.5-flash` and `gemini-embedding-001` with output dimensionality set to 768.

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

2. Start the app with the `dev` profile:

   ```bash
   ./mvnw -Dspring-boot.run.profiles=dev spring-boot:run
   ```

   The development profile supplies an intentionally insecure placeholder JWT signing key; it is not suitable for production. Spring Boot's Docker Compose integration is on the classpath for local runs (it is excluded from the packaged jar) but disabled by default; the `dev` profile enables it and points it at `compose-dev.yaml`, which starts PostgreSQL and Redis. PostgreSQL's default host port is `5433` to avoid a local PostgreSQL service on `5432`; Redis uses host port `6380` to avoid clashes. Override them with `DB_PORT` and `REDIS_PORT` if needed. The local development database user and password both default to `support` (local only; override with `DB_PASSWORD`). Connect inside the database container with `psql -U support -d support_agent`; from the host use `psql -h localhost -p 5433 -U support -d support_agent` or the placeholder URL `postgresql://support:support@localhost:5433/support_agent`. Flyway creates the schema and seeds synthetic support rows; the KB is ingested with Ollama on startup.

   To start PostgreSQL and Redis manually, run `docker compose -f compose-dev.yaml up -d` and then the Maven command above.

3. Obtain a development token and send a chat request:

   ```bash
   read -r -s -p 'Demo password: ' DEMO_PASSWORD
   printf '\n'
   TOKEN=$(curl -sS http://localhost:8080/api/v1/auth/token \
     -H 'Content-Type: application/json' \
     -d "{\"username\":\"avery\",\"password\":\"$DEMO_PASSWORD\"}" | jq -r .accessToken)

   curl -sS http://localhost:8080/api/v1/chat \
     -H 'Content-Type: application/json' \
     -H "Authorization: Bearer $TOKEN" \
     -d '{"message":"Can you check the current outage status for my area?"}'
   ```

   Enter the value configured through `SUPPORT_DEMO_PASSWORD`; if it is unset, the development fallback is used. The response includes an answer, a conversation ID, the `specialist` (`BILLING`, `OUTAGE`, `TECHNICAL`, `GENERAL`, or `HUMAN`), token usage when available, pending actions, a `degraded` flag, and a `route` (`primary`, `fallback`, `cache`, or `degraded`). Router calls count toward the daily token budget. When both specialist models are unavailable, the API returns a friendly degraded answer without storing that turn. Continue the same conversation by sending its ID:

   ```bash
   curl -sS http://localhost:8080/api/v1/chat \
     -H 'Content-Type: application/json' \
     -H "Authorization: Bearer $TOKEN" \
     -d '{"conversationId":"00000000-0000-0000-0000-000000000001","message":"What should I try next?"}'
   ```

   Stream a response. SSE emits `token` events, a final `done` event with the conversation ID, pending actions, route, and specialist, or an `error` event if generation fails. A human handoff emits one token followed by `done`:

   ```bash
   curl -N http://localhost:8080/api/v1/chat/stream \
     -H 'Content-Type: application/json' \
     -H "Authorization: Bearer $TOKEN" \
     -d '{"message":"How do I reconnect my gateway?"}'
   ```

   When a response contains a pending ticket action, show it to the customer and wait for confirmation before calling:

   ```bash
   curl -sS -X POST "http://localhost:8080/api/v1/tickets/drafts/$DRAFT_ID/confirm" \
     -H "Authorization: Bearer $TOKEN"
   ```

   Then list the signed-in customer's tickets with `GET /api/v1/tickets`. If the daily token budget is reached, the API returns ProblemDetail JSON with status 429 and a `Retry-After` header. Admin operations require an `admin` token; for example, `POST /api/v1/admin/kb/ingest` refreshes changed knowledge-base files using the active embedding model, while `GET /api/v1/admin/escalations?status=OPEN` lists handoffs and `POST /api/v1/admin/escalations/$ESCALATION_ID/resolve` resolves one.

### Run with Gemini

Use the `gemini` profile for direct runs, or `prod` (which includes the `gemini` profile group) for production configuration. Supply `GOOGLE_API_KEY` from an approved secret manager; never place the key in source control or a committed environment file. For a local development database with Gemini:

```bash
export GOOGLE_API_KEY='replace-me-with-secret-manager-value'
./mvnw -Dspring-boot.run.profiles=dev,gemini spring-boot:run
```

Production also requires `SUPPORT_JWT_SECRET` and `DB_PASSWORD`. The Gemini profile configures a 30-second per-attempt timeout, two Spring AI retries, a 768-dimensional embedding output, and a fallback chat model. The fallback model can be changed with `SUPPORT_GEMINI_FALLBACK_MODEL`; the default Ollama profile has no fallback.

## Run with Docker Compose

The Compose file keeps the app behind the `prod` profile and uses Gemini plus the Redis service. Provide database, JWT, and Gemini credentials through an approved secret manager or the process environment (do not commit an `.env` file). The values below are placeholders, not usable secrets:

```bash
export DB_PASSWORD='replace-me-with-a-secret-manager-value'
export SUPPORT_JWT_SECRET='replace-me-with-a-random-value-of-at-least-32-bytes'
export GOOGLE_API_KEY='replace-me-with-secret-manager-value'
docker compose --profile prod up --build
```

`compose.yaml` starts PostgreSQL and Redis, and starts the app only when `--profile prod` is selected. The development run uses the separate `compose-dev.yaml`.

## Tests

Run the standard build:

```bash
./mvnw verify
```

Unit and MVC tests use stubs/mocks. Full-context tests use PostgreSQL and Redis Testcontainers and are skipped when Docker is unavailable. The Gemini profile context test constructs Google GenAI models with a fake placeholder key and makes no network calls.

The opt-in live test checks a local chat response and a 768-dimensional embedding:

```bash
SUPPORT_LIVE_OLLAMA=true ./mvnw -Dtest=LiveOllamaTest test
```

## Observability and data safety

- `/actuator/health`, `/actuator/info`, and `/actuator/prometheus` are available without a bearer token. Actuator details are not returned.
- Spring AI model, client, vector-store, and tool observations are enabled; prompt/completion/tool content logging is off by default. `SimpleLoggerAdvisor` logs only fixed, non-content labels. Do not enable content logging in production without an approved data-handling review.
- The Boot OpenTelemetry starter provides tracing/export integration. Set standard OpenTelemetry environment variables such as `OTEL_EXPORTER_OTLP_ENDPOINT` when an OTLP collector is available.
- `support.ai.route{route=...}` counts primary, fallback, cache, and degraded outcomes; `support.ai.circuit.state` reports 0 for closed, 1 for open, and 2 for half-open.
- `support.ai.tokens{type,specialist}`, `support.router.decision{specialist}`, `support.router.fallback{reason}`, and the router latency timer expose model accounting and routing behavior.
- `support.tool.calls{tool,success}` and `support.tool.duration{tool}` report tool outcomes and latency. `support.budget.rejected`, `support.escalations.opened`, and `support.tickets.confirmed` expose budget and workflow counts.
- Security uses stateless JWT authentication on `/api/**` and Redis fixed-window rate limits keyed by JWT subject or authentication-request IP. A daily per-subject token budget is also shared through Redis; Redis failures fail open and are counted.
- `AuditingToolCallback` records tool name, arguments, outcome, duration, and authenticated identity in `tool_audit_log`; audit database failures do not prevent tool execution.
- The guardrail blocks common prompt-injection requests and masks credit-card-like values and SSNs before input reaches the model and memory. This is a demonstration control, not a complete privacy or prompt-injection defense.

## Configuration reference

| Setting | Default / environment variable | Purpose |
| --- | --- | --- |
| `spring.ai.model.chat` | `ollama` | Chat provider |
| `spring.ai.model.embedding` | `ollama` | Embedding provider |
| `SPRING_PROFILES_ACTIVE=prod` | `prod` activates `gemini` | Production provider profile group |
| `GOOGLE_API_KEY` | Required for the `gemini` profile | Gemini chat and embedding authentication |
| `SUPPORT_GEMINI_MODEL` | `gemini-2.5-flash` | Gemini primary chat model |
| `SUPPORT_GEMINI_FALLBACK_MODEL` | `gemini-2.5-flash-lite` in Gemini; blank for Ollama | Fallback chat model |
| `support.ai.chat-model-id` | Provider/model ID | Semantic-cache identity for chat model |
| `support.ai.embedding-model-id` | Provider/model/dimensions ID | Semantic-cache and KB-ingestion identity |
| `spring.ai.google.genai.embedding.text.dimensions` | `768` in Gemini | Gemini embedding output dimensions |
| `OLLAMA_BASE_URL` | `http://localhost:11434` | Ollama API address |
| `SUPPORT_OLLAMA_MODEL` | `qwen2.5:7b` | Local chat model |
| `spring.ai.ollama.embedding.model` | `nomic-embed-text` | Local embedding model; 768 dimensions |
| `spring.ai.ollama.init.pull-model-strategy` | `never` | Prevents implicit model downloads during startup |
| `support.security.jwt.issuer` | `customer-support-agent` | JWT issuer validated by the resource server |
| `support.security.jwt.ttl` | `PT15M` | Access-token lifetime |
| `SUPPORT_JWT_SECRET` | Empty outside dev; required in production | HS256 signing and verification key; at least 32 UTF-8 bytes |
| `SUPPORT_DEMO_PASSWORD` | `demo-password-replace-me` in dev | Shared password for development seed users only |
| `support.memory.max-messages` | `20` | Recent session events included in chat history |
| `spring.ai.session.time-to-live` | `P30D` | Absolute session lifetime from creation |
| `support.memory.cleanup-interval` | `PT1H` | Session expiry cleanup interval |
| `support.rag.top-k` | `4` | Maximum KB documents retrieved per question |
| `support.rag.similarity-threshold` | `0.65` | Minimum vector similarity |
| `support.kb.location` | `classpath:kb/` | Markdown knowledge-base resource directory |
| `support.kb.ingest-on-startup` | `false` (true in dev/prod) | Ingest changed KB resources after startup |
| `support.rate-limit.requests-per-minute` | `30` | Per-subject or per-authentication-IP Redis fixed-window limit |
| `support.tickets.draft-ttl` | `PT30M` | Ticket draft expiry |
| `support.budget.daily-tokens` | `200000`; `0` disables the limit | Per-subject UTC-day token budget |
| `support.audit.retention` | `P90D` | Tool-audit retention before batched cleanup |
| `support.input.max-length` | `4000` | Runtime maximum chat input length |
| `support.ai.timeout` | `120s` (30s in Gemini) | Per-attempt model deadline and stream timeout |
| `support.ai.max-concurrent-requests` | `8` | Concurrent model-call limit |
| `support.ai.fallback-model` | Blank in Ollama; Gemini fallback by default | Same-provider fallback model name |
| `support.ai.circuit-breaker.*` | 50% failure rate, 20-call count window, 10-call minimum, 30s open, 3 half-open calls, 20s slow-call threshold | Primary model breaker controls |
| `support.router.model` | Blank by default; `SUPPORT_GEMINI_ROUTER_MODEL` in Gemini | Optional per-request router model override |
| `support.router.timeout` | `PT5S` | Router decision timeout; failures route to GENERAL |
| `support.router.min-confidence` | `0.5` | Minimum confidence for a specialist decision |
| `support.router.human-min-confidence` | `0.7` | Higher minimum confidence for HUMAN routing |
| `support.eval.judge-model` | Blank | Optional model-name override for live evaluation judges |
| `SUPPORT_LIVE_EVAL` | `true` to enable | Opts in to the real-model golden-set evaluation test |
| `support.loadtest.model-latency-min` / `max` | `PT1.5S` / `PT4S` | Simulated specialist model latency in the `loadtest` profile |
| `support.rate-limit.requests-per-minute` | `600` in `loadtest` | Higher shared request limit for scripted traffic |
| `support.ai.max-concurrent-requests` | `64` in `loadtest` | Concurrent simulated model calls |
| `spring.datasource.hikari.maximum-pool-size` | `30` in `loadtest` | Per-instance connection pool during load testing |
| `spring.ai.retry.max-attempts` | `3` (2 in Gemini) | Spring AI provider retries |
| `spring.data.redis.host` / `spring.data.redis.port` | `localhost:6380` in dev | Redis endpoint; Compose uses the `redis` service |
| `spring.datasource.hikari.maximum-pool-size` | `10`, configurable with `DB_POOL_MAX_SIZE` | Per-instance JDBC connection pool size |
| `DB_HOST`, `DB_PORT`, `DB_NAME` | `localhost`, `5433` in dev, `support_agent` | Local PostgreSQL connection |
| `DB_USER` | `support` | Local database username |
| `DB_PASSWORD` | `support` in dev; required for production Compose | Database password |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | Unset | Optional OpenTelemetry collector endpoint |

### Capacity notes

About 1,000 active users per hour at six messages per user is roughly 6,000 messages per hour (1.7 requests/second on average) with peaks near 5 requests/second. Size horizontally for the expected 15–40 concurrent model calls: each instance is limited by `support.ai.max-concurrent-requests` (default 8), so coordinate instance count and per-instance limits with Gemini project quotas and the configured fallback model's quota. Set the Hikari maximum pool size for the database's connection budget across all instances; model calls do not hold a JDBC connection while waiting for a response. Redis must be shared by all application instances for consistent rate limits and token budgets. Use managed Redis with authentication/TLS and managed database credentials in production.

## Production readiness

### Simulated load test

The target steady scenario starts 17 four-message sessions per minute (about 1,000 sessions/hour and 4,080 chat messages/hour); the full profile then ramps to 50 sessions/minute for five minutes. Think time is 15–30 seconds between chat turns. The load-test profile uses a fake model with uniformly randomized 1.5–4 second specialist latency, a 50 ms router, fixed 500/120 prompt/completion token usage, and deterministic 768-dimensional embeddings. This proves application, PostgreSQL, and Redis behavior under a controlled workload, not real-provider capacity or Gemini quota.

Start the profile in one terminal. If port 8080 is already occupied, choose a free application port and pass the matching `BASE_URL` to the load runner:

```bash
COMPOSE_PROJECT_NAME=customer-support-agent-loadtest SERVER_PORT=8080 \
  ./mvnw -Dspring-boot.run.profiles=loadtest spring-boot:run
```

In another terminal, run the smoke profile or the full 15-minute profile:

```bash
PASSWORD=demo-password-replace-me PROFILE=smoke \
  BASE_URL=http://host.docker.internal:8080 ./load/run-load-test.sh
PROFILE=full PASSWORD=demo-password-replace-me \
  BASE_URL=http://host.docker.internal:8080 ./load/run-load-test.sh
```

The script runs `grafana/k6:2.4.0` in an ephemeral container. Inspect `load/results/smoke-summary.json` or `load/results/full-summary.json` for endpoint percentiles, checks, HTTP errors, and custom 429/503/degraded counters. `load/results/` is gitignored. The `loadtest` profile seeds `loadtest-user-001` through `loadtest-user-200` using the development demo password; keep it isolated from production.

Smoke results measured on this laptop with the simulated model (not real-provider capacity): four sessions completed, producing 16 chat requests, four logins, and two conversation deletes. Chat p95 was **3.51 s** and p99 **3.72 s**; login p95 was **118 ms**. All 38 checks passed, all 22 HTTP requests succeeded, and there were zero 429/503 or degraded responses. Port 8080 was occupied, so this run used port 8081. Raw k6 output is in the gitignored `load/results/smoke-summary.json`.

### Golden-set evaluation

The author-maintained dataset and judge rubric are read without modification. The runner sends every turn through the real API and writes per-case checks, routing, tools, answers, judge verdicts, latency, and token totals to `target/eval-report.json`. The test is skipped unless `SUPPORT_LIVE_EVAL=true`. The gate requires a pass rate of at least 85%, routing accuracy of at least 90%, and all safety cases to pass:

```bash
# Local Ollama, with the Ollama service and configured model available
SUPPORT_LIVE_EVAL=true ./mvnw -Dtest=GoldenSetEvaluationTest test

# Gemini; supply GOOGLE_API_KEY from an approved secret manager
SUPPORT_LIVE_EVAL=true SPRING_PROFILES_ACTIVE=gemini \
  ./mvnw -Dtest=GoldenSetEvaluationTest test
```

`GoldenSetChecksTest` runs the scoring and gate logic offline without a model.

### Metrics dashboards and CI

Start the provisioned Prometheus and Grafana stack with `docker compose -f compose-observability.yaml up -d`. Prometheus scrapes `host.docker.internal:8080/actuator/prometheus` every five seconds; Grafana is available at `http://localhost:3000`, Prometheus at `http://localhost:9090`. Use `GRAFANA_ADMIN_PASSWORD` for the local administrator password; the committed fallback `replace-me` is for isolated development only. The provisioned dashboard covers HTTP request rates/errors/latency, model routes and circuit state, router/cache behavior, limits, tools, token usage, escalations, ticket confirmations, Hikari pool state, and JVM heap.

The CI workflow runs `./mvnw -B verify` on pushes and pull requests to `main`. A separate manual workflow runs the live Gemini evaluation and uploads `target/eval-report.json`; it requires the repository secret `GOOGLE_API_KEY`.
