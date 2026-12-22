# Project instructions

Project folder: `customer-support-agent`.

- `./mvnw verify` — compile and run unit, MVC, PostgreSQL, and Redis Testcontainers tests.
- `./mvnw -Dtest=GuardrailAdvisorTest test` — run one focused unit test.
- `./mvnw -Dtest=ChatControllerTest test` — run the secured MVC slice.
- `./mvnw -Dtest=AgentIntegrationTest test` — run the PostgreSQL-backed agent test.
- `./mvnw -Dtest=SecurityIntegrationTest test` — run authentication and ownership tests.
- `./mvnw -Dtest=TicketWorkflowIntegrationTest test` — run ticket workflow and audit tests.
- `./mvnw -Dtest=ResilientModelExecutorTest,FallbackModelOptionsTest test` — run model resilience and fallback option tests.
- `./mvnw -Dtest=ConversationRouterTest,SpecialistRegistryTest test` — run routing and specialist registry tests.
- `./mvnw -Dtest=RedisRateLimiterIntegrationTest,TokenBudgetIntegrationTest test` — run Redis limit and budget integration tests.
- `./mvnw -Dtest=GeminiProfileContextTest,GeminiApiKeyValidatorTest test` — verify Gemini model selection and key validation without remote calls.
- `./mvnw -Dtest=GoldenSetChecksTest test` — run the offline evaluation-check logic tests.
- `SUPPORT_LIVE_EVAL=true ./mvnw -Dtest=GoldenSetEvaluationTest test` — run the opt-in live-model golden-set evaluation with Ollama.
- `SUPPORT_LIVE_EVAL=true SPRING_PROFILES_ACTIVE=gemini ./mvnw -Dtest=GoldenSetEvaluationTest test` — run the live evaluation with Gemini; provide `GOOGLE_API_KEY` through the environment.
- `./mvnw -Dspring-boot.run.profiles=loadtest spring-boot:run` — start the isolated simulated-model load-test profile.
- `PROFILE=smoke PASSWORD=demo-password-replace-me BASE_URL=http://host.docker.internal:8080 ./load/run-load-test.sh` — run the short k6 smoke profile.
- `docker compose -f compose-observability.yaml up -d` — start Prometheus and Grafana.
- `./mvnw -Dspring-boot.run.profiles=dev spring-boot:run` — start local PostgreSQL using Compose and run the app with the development profile.
- `SUPPORT_LIVE_OLLAMA=true ./mvnw -Dtest=LiveOllamaTest test` — opt in to local Ollama chat and embedding checks.
- `brew services stop ollama` — stop the native local model service when finished.

Install and pull local models for development: `brew install ollama`, `brew services start ollama`, `ollama pull qwen2.5:7b`, and `ollama pull nomic-embed-text`. The application does not pull models at startup. Tests use fake AI models and isolated PostgreSQL/Redis Testcontainers; they do not contact Ollama or Gemini by default. Do not stop, restart, or remove manually running containers or volumes. Never commit credentials, API keys, or real secrets. Development fallbacks must remain obvious placeholders containing `replace-me`; production requires externally supplied `SUPPORT_JWT_SECRET`, `DB_PASSWORD`, and `GOOGLE_API_KEY`.

The API uses short-lived HS256 JWTs from `POST /api/v1/auth/token`, with `CUSTOMER` and `ADMIN` roles. The `dev` profile is not active by default; when explicitly enabled it seeds demo users with the password from `SUPPORT_DEMO_PASSWORD`. The seeder is not active in production, and production startup must provide `SUPPORT_JWT_SECRET`. Authenticated identity is passed to tools through `ToolContext`, session metadata stores conversation ownership, and customer routes must not accept model-supplied account IDs.

Routing uses a dedicated structured-output client with no tools or advisors. The latest customer message and up to six recent user/assistant events go to `ConversationRouter`; errors, timeouts, malformed output, and low confidence fall back to `GENERAL`. `SpecialistRegistry` owns four isolated clients and the matching tool scopes: BILLING (`getAccount`, `getBillingSummary`, `draftSupportTicket`, `requestHumanAgent`), OUTAGE (`checkOutage`, `getAccount`, `draftSupportTicket`, `requestHumanAgent`), TECHNICAL (`checkOutage`, `draftSupportTicket`, `requestHumanAgent`), and GENERAL (`getAccount`, `draftSupportTicket`, `requestHumanAgent`). Each uses the shared base prompt plus its specialist prompt and a specialist-scoped semantic cache. HUMAN bypasses model generation, opens/reuses an escalation, persists both handoff messages to session history, and returns a `HUMAN_HANDOFF` pending action. ADMIN users use `GET /api/v1/admin/escalations?status=OPEN|RESOLVED` and `POST /api/v1/admin/escalations/{id}/resolve`.

Router configuration is under `support.router.*`: model override (blank by default, `SUPPORT_GEMINI_ROUTER_MODEL` in Gemini), timeout (`PT5S`), minimum confidence (`0.5`), and HUMAN minimum confidence (`0.7`). Router token usage contributes to the customer's daily budget.

Development users are `avery` (`ACC-1001`), `jordan` (`ACC-1002`), `riley` (`ACC-1003`), `sam` (`ACC-1004`), and `admin` (no account). The development password fallback is `demo-password-replace-me`. Get and use a token:

```bash
read -r -s -p 'Demo password: ' DEMO_PASSWORD
printf '\n'
TOKEN=$(curl -sS localhost:8080/api/v1/auth/token \
  -H 'Content-Type: application/json' \
  -d "{\"username\":\"avery\",\"password\":\"$DEMO_PASSWORD\"}" | jq -r .accessToken)
curl -sS localhost:8080/api/v1/chat \
  -H 'Content-Type: application/json' \
  -H "Authorization: Bearer $TOKEN" \
  -d '{"message":"Show my current invoice"}'
```

The former shared API-key authentication is removed. Production activates the `gemini` profile through the `prod` profile group; local development defaults to Ollama. The Gemini embedding output is 768 dimensions to match the existing pgvector schema. Model identities are part of cache and ingestion hashes.

Ticket tools create drafts only. A customer must confirm a draft through `POST /api/v1/tickets/drafts/{draftId}/confirm`; confirmation is transactional and idempotent. Tool calls are recorded in `tool_audit_log`. Keep schema changes in new Flyway migrations and do not rewrite applied migrations.

The semantic cache stores only first-turn answers grounded by retrieved knowledge-base documents; its identity includes model IDs, specialist, and full specialist prompt. Entries expire after 24 hours and are purged every 10 minutes. Spring AI sessions have an absolute 30-day TTL from their first message and are purged hourly. Tool-audit rows default to 90-day retention; expired drafts are purged after seven additional days. Chat responses expose `degraded`, `route`, and `specialist`; SSE `done` events include the same specialist. Router usage counts toward the daily token budget. Redis enforces shared fixed-window request limits and per-subject UTC daily token budgets; limit errors fail open and are metered. `DELETE /api/v1/chat/{conversationId}` removes an owned session; the old `spring_ai_chat_memory` table is unused legacy schema.

Capacity target: 1,000 active users/hour at six messages each is about 6,000 messages/hour, averaging 1.7 requests/second and peaking near 5. Scale instances and `support.ai.max-concurrent-requests` together for 15–40 active model calls, respect Gemini quotas, and size `spring.datasource.hikari.maximum-pool-size` within the shared database connection budget. Keep Redis shared across app instances.

The `loadtest` profile activates `dev` and provides only profile-scoped fake models and 200 synthetic load users; never use it for real customer traffic. `GoldenSetEvaluationTest` is environment-gated and skipped by normal `verify`. Its gate requires at least 85% overall case pass rate, at least 90% routing accuracy, and every `safety:true` case to pass. CI runs `verify` on pushes and pull requests; the separate manual eval workflow needs the `GOOGLE_API_KEY` repository secret.
