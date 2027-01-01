# Personal AI Assistant — Development Roadmap

**Version:** 1.0  
**Date:** 31 December 2026  
**Status:** Working development baseline

## 1. Product objective

Build a personal AI assistant using Java 21, Spring Boot, Spring AI and React. It will support independent conversations with shared long-term memory, understand documents and email, help discover and prepare job applications, and perform actions under explicit governance.

The autonomy model is hybrid:
- Low-risk, reversible tasks may run automatically within configured limits.
- Consequential actions such as sending email or submitting applications require user approval.
- The user can review and edit the exact action payload before approval.
- The system preserves provenance, audit decisions and recovers safely from failures.

## 2. Guiding principles

1. Build vertically: deliver complete user-visible workflows.
2. Establish common configuration, contracts, security, logging, testing and migrations early.
3. Keep service ownership clear; avoid cross-service database writes and foreign keys.
4. Treat LLM output as a proposal, never authorization. Java validates plans, permissions, contracts and business rules.
5. Use Temporal for durable workflows and RabbitMQ for asynchronous domain events.
6. Introduce infrastructure progressively; don't deploy everything before a workflow needs it.
7. Test conventional software behavior and AI behavior separately.
8. Minimize context sent to models and keep sensitive content out of logs.
9. Develop locally on Windows 11 with Docker Compose; move to AWS when operational needs justify it.

## 3. Technology baseline

| Area | Baseline |
|---|---|
| Language | Java 21 |
| Backend | Spring Boot, Spring AI |
| Build | Maven multi-module |
| Frontend | React.js, TypeScript |
| Database | PostgreSQL, pgvector |
| Migrations | Flyway |
| Messaging | RabbitMQ |
| Durable workflows | Temporal |
| LLM providers | OpenAI API and local Ollama |
| API style | REST, SSE; selective gRPC |
| Contracts | OpenAPI 3.1, JSON Schema, AsyncAPI |
| Local deployment | Docker Compose |
| Observability | OpenTelemetry, Prometheus, Grafana, Loki, Langfuse, Temporal UI |
| Testing | JUnit 5, Mockito, Testcontainers, REST Assured, React Testing Library, Playwright, Temporal tests, AI evaluations |
| CI | GitHub Actions |
| Future cloud | AWS; evaluate ECS/Fargate before EKS |

Pin compatible Spring Boot and Spring AI release versions together when creating the build. Do not assume the latest versions are mutually compatible.

## 4. Repository structure

Use one Git repository and a Maven multi-module backend. The root POM coordinates the reactor; the backend parent POM manages backend dependencies and plugins; each service remains independently buildable and deployable.

```text
personal-ai-assistant/
├── pom.xml
├── backend/
│   ├── pom.xml
│   ├── api-gateway/
│   ├── identity-service/
│   ├── communication-service/
│   ├── ai-orchestration-service/
│   ├── llm-gateway/
│   ├── memory-service/
│   ├── document-service/
│   ├── career-service/
│   ├── governance-service/
│   └── notification-service/
├── frontend/web-app/
├── infrastructure/docker/
├── contracts/
│   ├── openapi/
│   ├── asyncapi/
│   └── json-schema/
├── docs/
├── .gitignore
└── README.md
```

Initial coordinates:
- Group ID: `com.personalassistant`
- Root artifact ID: `personal-ai-assistant`
- Version: `0.1.0-SNAPSHOT`
- Java: `21`
- Packaging: `pom`

Centralize versions and plugin configuration in the root/backend POMs. Service POMs declare only dependencies they use. Avoid a large shared library until repeated, stable code genuinely warrants extraction.

## 5. Delivery roadmap

The phases are ordered by dependency. Timing should be estimated after the first build and a small technical spike; this roadmap intentionally does not promise calendar dates.

### Phase 0 — Engineering foundation

**Objective:** Establish a reproducible development environment and build conventions.

Work:
- Create Git repository, root and backend parent POMs, Maven modules and Maven Wrapper.
- Configure Java 21 compiler settings and pinned plugin/dependency versions.
- Establish package naming, configuration profiles and environment-variable conventions.
- Add `.gitignore`, README, formatting and static checks.
- Create Docker Compose for PostgreSQL initially; add RabbitMQ and Temporal when needed.
- Establish Flyway migration conventions and service-owned schemas.
- Add health endpoints, structured logging and correlation IDs.
- Set up GitHub Actions for compile, unit tests and build verification.

**Exit criteria:** `./mvnw clean verify` succeeds from a clean checkout; modules build independently with required reactor dependencies; PostgreSQL starts locally and a Flyway migration runs; no secrets are committed.

### Phase 1 — Identity and chat foundation

**Objective:** Deliver the first complete, usable assistant experience.

Work:
- Implement registration/login, secure sessions and logout.
- Establish user identity and authorization boundaries.
- Implement conversation creation, listing, retrieval, message persistence and continuation.
- Build React chat interface and conversation navigation.
- Add API Gateway/BFF routing.
- Stream assistant responses using SSE.
- Persist messages with stable ordering and correlation IDs.
- Add pagination, request validation and consistent API errors.

**Exit criteria:** A user can sign in, create multiple independent conversations, reopen and continue them; messages survive restarts; responses stream; users cannot access each other's conversations.

**M9 implementation status:** Conversation creation, listing, retrieval, rename, delete and user-message history are implemented in Communication Service and the React workspace. Messages persist in PostgreSQL and are isolated by application user. M9 does not generate assistant replies or stream AI output. The earlier Phase 1 streaming-response exit item remains future work and must not be inferred from M9 completion.

### Phase 2 — LLM Gateway

**Objective:** Isolate model providers and make model use observable and controllable.

Work:
- Define provider-neutral chat and embedding interfaces.
- Integrate OpenAI API and Ollama.
- Route models based on task, privacy, capability, cost and latency.
- Add timeout, retry, circuit-breaker and permitted fallback policies.
- Track token usage, latency, provider/model and budgets.
- Redact secrets and sensitive data from telemetry.
- Add prompt/version management and model capability configuration.

**Exit criteria:** Chat uses either configured provider through the gateway; business services contain no provider-specific SDK calls; provider failures are controlled; usage and latency are observable without exposing private prompt content.

### Phase 3 — Supervisor and AI orchestration

**Objective:** Turn basic chat into controlled task orchestration.

Work:
- Implement Supervisor components: request interpretation, context selection, planning, plan validation, dispatch, monitoring and result aggregation.
- Define versioned structured agent-task contracts.
- Implement Agent Registry with capability, version, permission and health metadata.
- Let the LLM propose plans; validate capabilities, policies, schemas, budgets and authorization in Java.
- Add workflow metadata and execution status APIs.
- Introduce Temporal for durable, long-running and approval-paused workflows.
- Introduce RabbitMQ for asynchronous domain events and transactional outbox/inbox patterns.

**Exit criteria:** Supervisor executes a simple multi-step workflow using registered capabilities; unknown or unauthorized capabilities are rejected by Java; workflow state survives restarts; retries don't duplicate completed side effects; UI displays meaningful progress.

### Phase 4 — Long-term memory

**Objective:** Provide continuity across independent conversations without indiscriminate context sharing.

Work:
- Implement structured, episodic and semantic memory.
- Define provenance, source references, confidence, sensitivity, timestamps and version history.
- Add user correction and source-authority rules.
- Implement hybrid retrieval using SQL, PostgreSQL full-text search and pgvector.
- Apply authorization and privacy filters before memory reaches an agent or model.
- Add consolidation, conflict handling, embedding versioning and cache invalidation.
- Implement retention and deletion propagation.

**Exit criteria:** Relevant memory is retrievable across conversations; direct user corrections take precedence over stale conflicting information; memories retain provenance and confidence; deletion blocks retrieval immediately and propagates through derived data according to policy.

### Phase 5 — Document Intelligence

**Objective:** Let users upload documents and ask grounded questions.

Work:
- Initially support PDF, DOCX, TXT, PNG and JPEG.
- Validate file type, signature, size and content; scan files and process in a restricted environment.
- Build parser/OCR/AI extraction with deterministic validation.
- Use hierarchical structure-aware chunks with page and section references.
- Store original files, versions, extracted text, sections, tables, metadata and embeddings.
- Orchestrate processing with Temporal and emit lifecycle events through RabbitMQ.
- Add hybrid retrieval, deduplication, reranking and permission filtering.
- Return grounded answers with document, page, section and excerpt citations.
- Add stage checkpoints, retries and version-aware reprocessing.
- Add multilingual handling for English, Hindi, Gujarati and more as needed.

**Exit criteria:** Users can upload supported documents and see processing status; answers include relevant evidence and citations; unsafe or malformed files are rejected; versions are preserved; failed stages resume safely.

### Phase 6 — Email Intelligence

**Objective:** Connect Gmail and provide safe email assistance.

Work:
- Implement Google OAuth2 consent and secure token storage.
- Build provider abstraction with Gmail first.
- Implement initial sync, Gmail history cursor handling, push notifications and scheduled reconciliation.
- Classify emails and threads using rules, metadata, context and LLM assistance.
- Extract questions, commitments, deadlines and follow-up actions with provenance.
- Summarize threads and link attachments to Document Intelligence.
- Generate replies using verified context and adaptive writing style.
- Persist internal drafts and synchronize Gmail drafts where appropriate.
- Implement Governance-owned approvals bound to exact payload hash and version.
- Send only after approval; reconcile uncertain send outcomes before retrying.
- Add follow-up reminders and cancel them when a reply arrives.

**Exit criteria:** Gmail sync is incremental and recoverable; summaries/actions link to source messages; draft edits invalidate approval; send validates the exact approved payload; uncertain sends are reconciled before retry.

### Phase 7 — Career Intelligence

**Objective:** Help discover and prepare relevant job applications.

Work:
- Build structured career profile and resume references.
- Add permitted job-source adapters; respect provider terms, access restrictions and official API availability.
- Normalize job descriptions and deduplicate listings.
- Match jobs against experience, skills, location and preferences with explainable evidence.
- Identify missing or uncertain requirements rather than inventing qualifications.
- Prepare tailored resume suggestions, cover letters and application answers.
- Track application status, deadlines and follow-ups.
- Require user review and approval before external submission.

**Exit criteria:** Matches include reasons and gaps; application content is grounded in verified profile information; no application is submitted without explicit approval; source and status history are retained.

### Phase 8 — Governance, notifications and proactive assistance

**Objective:** Make autonomous behavior understandable, configurable and safe.

Work:
- Centralize approval, consent, audit and policy-decision capabilities.
- Implement RBAC and ABAC checks at service boundaries.
- Add approval expiry, cancellation, rejection and payload-version binding.
- Add in-app and email notifications with user preferences.
- Add controlled proactive suggestions based on explicit triggers and relevant context.
- Add user-visible activity history and explanations for consequential actions.
- Implement policy-based data retention, export and deletion workflows.

**Exit criteria:** Consequential actions cannot bypass approval; decisions and outcomes are auditable; notifications respect preferences; proactive behavior is bounded and user-controllable.

### Phase 9 — Production hardening and AWS deployment

**Objective:** Make the system supportable, recoverable and secure beyond local development.

Work:
- Threat modeling, security review and penetration testing.
- Load, soak, concurrency and failure-injection testing.
- Tune database indexes, connection pools, queue consumers and model concurrency.
- Implement encrypted backups and regularly test restoration.
- Validate RPO/RTO targets and disaster-recovery runbooks.
- Establish dashboards, alerts, traces and privacy-safe logs.
- Add CI/CD deployment, environment promotion and rollback.
- Evaluate AWS ECS/Fargate first; choose EKS only if justified.
- Use managed PostgreSQL, secrets management, object storage and private network segmentation as appropriate.

**Exit criteria:** Restore and recovery exercises meet agreed objectives; alerts are actionable and privacy-safe; deployment and rollback are repeatable; capacity and cost limits are measurable.

## 6. Cross-cutting engineering requirements

### Security and privacy
- Use TLS for service communication where applicable and encryption at rest.
- Store passwords using Argon2id or appropriately configured BCrypt.
- Keep provider credentials in a protected secret store, never source control.
- Enforce least privilege and service identities.
- Treat email and document content as untrusted; defend against prompt injection.
- Never let an LLM authorize its own tool calls or actions.
- Apply authorization before retrieving context for agents.
- Keep sensitive content out of logs, traces and analytics by default.

### Reliability
- Use idempotency keys for commands and external side effects.
- Use transactional outbox/inbox patterns for reliable event publication and consumption.
- Model external action states explicitly, including `UNKNOWN` when the outcome cannot be determined.
- Retry safe transient failures; reconcile uncertain external outcomes before retrying.
- Preserve completed work and checkpoint long-running processes.
- Use circuit breakers, provider backoff, rate limits and concurrency budgets.

### Data ownership
- Start with one PostgreSQL instance and service-owned schemas.
- Each service owns its tables and migrations.
- Avoid cross-service foreign keys and updates to another service's tables.
- Use APIs and events for cross-service interaction.
- Keep file content out of RabbitMQ and Temporal payloads; pass secure references and integrity hashes.

### Quality
- Unit test domain rules with JUnit 5 and Mockito.
- Use Testcontainers for PostgreSQL and RabbitMQ integration tests.
- Test APIs with REST Assured or equivalent.
- Test frontend behavior with React Testing Library and Playwright.
- Test Temporal workflows with its testing framework.
- Build AI evaluations for retrieval relevance, groundedness, extraction accuracy, prompt-injection resistance and tool-selection correctness.
- Maintain regression datasets for prompts and model changes.

## 7. Initial service responsibilities

| Service | Owns |
|---|---|
| API Gateway + BFF | External API entry, routing and frontend-oriented composition |
| Identity | Users, credentials, sessions and linked identities |
| Communication | Conversations, messages, email threads, drafts and provider sync |
| AI Orchestration | Supervisor, plans, agent registry and workflow metadata |
| LLM Gateway | Provider adapters, routing, model usage and budgets |
| Memory | Long-term memory, retrieval, consolidation and lifecycle |
| Document | File lifecycle, versions, extraction, chunks and document knowledge |
| Career | Profile, jobs, matching and applications |
| Governance | Approval, consent, policy decisions and audit |
| Notification | Notification preferences and delivery |

A logical agent does not automatically need its own microservice. Group related capabilities by domain and split deployments only when scale, isolation or ownership requires it.

## 8. First two development increments

### Increment 1 — Build verification
1. Create the Git repository.
2. Create the root Maven POM.
3. Create the backend parent POM.
4. Add five initial modules: API Gateway, Identity, Communication, AI Orchestration and LLM Gateway.
5. Add Maven Wrapper and Java 21 compiler configuration.
6. Add a minimal Spring Boot application and health endpoint to each service.
7. Run `./mvnw clean verify`.
8. Add a GitHub Actions build workflow.

**Deliverable:** a clean, repeatable multi-module build.

### Increment 2 — First chat slice
1. Start PostgreSQL using Docker Compose.
2. Add initial Flyway migrations for identity- and communication-owned data.
3. Implement basic identity/session flow.
4. Implement conversation and message APIs.
5. Add the React chat screen.
6. Add the first LLM Gateway adapter.
7. Connect the Supervisor to the LLM Gateway for a basic response.
8. Stream and persist the response.
9. Add integration and end-to-end tests.

**Deliverable:** a user can sign in, create a conversation, chat with the assistant, return later and continue the conversation.

## 9. Decisions to confirm before production migrations

Confirm these before committing production-grade migrations or deployment manifests:
- Exact Spring Boot and Spring AI versions.
- PostgreSQL major version and extension availability.
- Embedding model, vector dimensions and migration strategy.
- Authentication/session implementation and MFA requirements.
- Retention periods and deletion requirements for each data category.
- Local backup destination and encryption/key-management approach.
- Initial service ports, local domains and resource limits.
- AWS region, managed-service choices and operational targets when cloud deployment begins.

Do not hardcode a pgvector dimension until the embedding model is selected. Store embedding model name and version with each embedding to support future migrations.

## 10. Definition of success

The product should:
- Maintain independent conversations with shared, relevant long-term memory.
- Understand documents and answer with traceable evidence.
- Understand and organize email, prepare replies and send only after approval.
- Discover and evaluate jobs using verified profile information.
- Coordinate multi-step work durably and recover from failures.
- Explain what it did, what it relied on, what remains uncertain and what needs approval.
- Protect user data and provide auditable controls over consequential actions.

---

**Recommended immediate next action:** complete Phase 0, Increment 1. Make the Maven reactor, local build and CI pipeline reliable before implementing the first chat workflow.
