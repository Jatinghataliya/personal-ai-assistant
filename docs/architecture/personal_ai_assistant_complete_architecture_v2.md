# Personal AI Assistant — Complete Architecture Specification

**Version:** 2.0  
**Status:** Consolidated architecture baseline  
**Primary stack:** Java 21, Spring Boot, Spring AI, React.js  
**Initial deployment:** Windows 11 with Docker Compose  
**Future deployment:** AWS  
**Architecture:** Domain-oriented microservices, hybrid multi-agent orchestration, event-driven workflows

## 1. Purpose and product vision

This document consolidates the decisions made for the Personal AI Assistant platform: core platform architecture, Supervisor and multi-agent orchestration, long-term memory, Document Intelligence and Email Intelligence.

The product is a chat-based personal assistant that understands requests, maintains useful long-term context, connects to external services and executes multi-step tasks. Initial high-value capabilities include email intelligence, job discovery and application support, document understanding, cross-conversation memory and controlled proactive assistance.

This is an architectural baseline. Detailed API schemas, ERDs, event definitions, Temporal workflow specifications, deployment manifests, infrastructure sizing and threat models remain detailed-design deliverables.

### Core principles

- LLMs interpret, reason and propose; Java services enforce business rules and authorization.
- Consequential external actions require explicit approval bound to the exact action payload.
- Low-risk tasks may run autonomously under policy.
- Emails, documents, job descriptions and other external content are untrusted input, not system instructions.
- Durable workflows must survive restarts and recover safely.
- Privacy policy overrides model cost, latency or availability.
- Service and data ownership must remain explicit.
- Build incrementally; introduce infrastructure and separate deployments only when justified.

## 2. Technology baseline

| Area | Decision |
|---|---|
| Backend | Java 21, Spring Boot |
| AI integration | Spring AI |
| Frontend | React.js |
| Models | OpenAI API + local Ollama |
| Model routing | Custom LLM Gateway |
| Database | PostgreSQL |
| Vector search | pgvector |
| Full-text search | PostgreSQL full-text search |
| Durable workflows | Temporal |
| Messaging | RabbitMQ |
| API access | API Gateway + BFF |
| Synchronous communication | REST; selective gRPC |
| Asynchronous communication | RabbitMQ events |
| Frontend streaming | SSE; selective WebSocket if justified |
| Authentication | Google OAuth2 + email/password |
| Authorization | RBAC + ABAC + policy engine |
| Storage | Protected local storage initially; object storage/S3 later |
| Observability | OpenTelemetry, Prometheus, Grafana, Loki, Langfuse, Temporal Web UI |
| Testing | JUnit 5, Mockito, Testcontainers, REST Assured, React Testing Library, Playwright, Temporal tests and AI evaluations |
| Local deployment | Docker Compose on Windows 11 |
| CI/CD | GitHub Actions |
| Future cloud | AWS; evaluate ECS/Fargate first, EKS only if justified |

## 3. Platform architecture and service boundaries

The platform consists of:

1. **Presentation:** React web application.
2. **API access:** API Gateway and BFF.
3. **Domain services:** Identity, AI Orchestration, Communication, Career, Memory, Governance, LLM Gateway and Notification.
4. **Document Intelligence:** document lifecycle, processing, indexing and retrieval capability.
5. **Workflow/messaging:** Temporal and RabbitMQ.
6. **Integration:** Gmail, permitted job-source adapters, MCP servers and other external providers.
7. **Data:** PostgreSQL + pgvector, protected file/object storage and audit records.
8. **Observability:** metrics, logs, traces, AI telemetry and workflow monitoring.

| Service | Ownership |
|---|---|
| API Gateway + BFF | Routing, request aggregation, authentication integration, rate limiting and frontend APIs |
| AI Orchestration | Supervisor, planning, delegation, execution monitoring and response synthesis |
| Communication | Conversations, email messages, threads, drafts and email business workflows |
| Career | Job discovery, normalization, matching, resumes, applications and tracking |
| Memory | Shared long-term memory, provenance, validation, retrieval and lifecycle |
| Identity | Users, credentials, OAuth identity links, sessions |
| Governance | Approvals, consent, policy decisions, audit and privacy lifecycle coordination |
| LLM Gateway | Model/provider abstraction, routing, privacy controls, budgets and telemetry |
| Notification | Notifications, reminders, delivery preferences and read/unread state |
| Document Intelligence | Document ingestion, versioning, processing, extraction, indexing and grounded retrieval |

These are domain boundaries, not a requirement that every logical component or agent run as a separate deployment. Initially group related capabilities and split them only when workload, isolation, scaling or release independence requires it.

## 4. Supervisor Agent and multi-agent architecture

### 4.1 Agent model

Use a hybrid hierarchical multi-agent architecture. The Supervisor coordinates requests; specialized agents handle domain tasks; Java services enforce policy and business rules; Temporal manages durable workflows; RabbitMQ distributes asynchronous events.

Initial logical agents:

| Agent | Domain | Responsibility |
|---|---|---|
| Supervisor | AI Orchestration | Interpret, plan, delegate, monitor and synthesize |
| Email Agent | Communication | Classify emails, understand threads, extract actions and draft replies |
| Job Discovery Agent | Career | Discover and normalize permitted job listings |
| Job Matching Agent | Career | Match job requirements against verified profile information |
| Application Agent | Career | Prepare, validate, submit with required approval and track applications |
| Memory Agent | Memory | Retrieve, extract, validate, update and consolidate memory |
| Document capabilities | Document Intelligence | Extract, interpret, index and validate document content |

### 4.2 Supervisor components

Logical components within AI Orchestration:

1. Request Interpreter.
2. Context Manager.
3. Planning Engine.
4. Plan Validator.
5. Agent Dispatcher.
6. Execution Monitor.
7. Result Aggregator / Response Generator.

### 4.3 Execution model

Confirmed approach: **LLM reasoning with Java-controlled execution**.

1. LLM interprets the request and proposes a plan/dependency graph.
2. Java validates capabilities, contracts, permissions, constraints and budgets.
3. Temporal executes durable workflows.
4. Specialized agents perform assigned tasks.
5. Java services validate results and authorize external actions.
6. Supervisor aggregates results and provides user-facing progress.

The Supervisor is stateless with respect to durable workflow execution. Conversation Service stores chat history, Memory Service stores long-term memory, Temporal stores workflow state, PostgreSQL stores business/task metadata and Governance/Audit stores approval and audit records.

### 4.4 Agent contracts and registry

Use standardized, versioned structured task contracts. Representative input fields:

- `taskId`, `workflowId`, `conversationId`, `userId`
- `agentType`, `taskType`, `input`
- `contextRefs`, `constraints`, `deadline`, `correlationId`

Representative response fields:

- `taskId`, `status` (success/partial success/failure)
- `result`, `errors`, `warnings`
- `metadata` (duration, model and execution details)

Do not pass full conversation history or full personal profiles to every agent. Pass only relevant context or secure references.

The Agent Registry records actual capabilities, supported contract versions, handlers/endpoints, permissions, health and version. LLM proposes routing; registry resolves available capabilities; Java validates selection and authorization. Never invent unavailable agents or tools.

### 4.5 Planning, concurrency and recovery

- LLM proposes a task dependency graph; Java validates it; Temporal executes it.
- Independent tasks may run in parallel; dependencies are enforced.
- Separate limits apply to agent concurrency, LLM call concurrency, provider quotas and workflow budgets.
- Apply timeouts, backpressure, priorities, idempotency and deadlines.
- Preserve completed results, retry temporary failures, checkpoint and resume safe work.
- Pause and request human intervention for uncertain or consequential outcomes.

### 4.6 Conversation and ambiguity handling

- Each conversation has independent history and active context.
- Relevant long-term memory is shared across conversations.
- Conversation ID, Workflow ID, Task ID and memory references have distinct purposes.
- Retrieve relevant memory before asking the user to repeat known information.
- Use reasonable defaults for optional details and state assumptions.
- Ask focused questions when critical information is missing.
- Never infer permission for consequential actions from vague instructions or prior behavior.

### 4.7 Progress communication

Use SSE for meaningful milestones. Filter internal events and show workflow started, task completed, approval required, failure and completion. Reconnection should retrieve current workflow status. Do not expose raw internal reasoning or unrestricted tool output.

## 5. Memory architecture

### 5.1 Memory types

- **Structured:** verified facts, skills, experience, preferences and goals.
- **Episodic:** conversations, recruiter interactions, interviews, applications and workflow outcomes.
- **Semantic:** embeddings and references for documents, projects and technical discussions.

### 5.2 Lifecycle and record model

Lifecycle: capture → classify → validate → store with provenance → retrieve → consolidate → archive/expire/delete.

Memory records should include user ID, type, subject/attribute, value, source reference, confidence, verification status, validity period, timestamps, sensitivity, version and status.

### 5.3 Authority and conflict resolution

Consider explicit correction, user confirmation, source reliability, recency, context and validity. An explicit correction overrides an older resume. A newer resume may be authoritative for current applications without erasing historical experience. Inferred preferences cannot override explicit instructions. High-impact conflicts require clarification. Retain provenance and version history.

### 5.4 Retrieval and freshness

Use SQL for exact facts, PostgreSQL full-text for keywords, pgvector for semantic similarity and ranking by relevance, authority, recency, confidence and validity. Apply privacy/authorization filters before agent access. Vector similarity is a retrieval aid, not proof.

Consolidate duplicates carefully, preserve history, distinguish archive/expire/forget/delete, keep PostgreSQL as source of truth, update embeddings and indexes, invalidate affected caches and recheck authoritative sources for time-sensitive facts.

## 6. Document Intelligence architecture

### 6.1 Purpose and processing model

Document Intelligence processes uploaded and authorized external documents, making content searchable and reusable by other services.

Use hybrid processing: traditional parsers, OCR, AI extraction and deterministic validation.

Lifecycle:

1. Ingest from upload or authorized integration.
2. Validate format, signature, size and security.
3. Store original and create immutable version metadata.
4. Extract text, structure, tables, images and page references.
5. Detect language and document structure.
6. Chunk by structure, semantic boundaries and token limits.
7. Extract facts with confidence and provenance.
8. Generate embeddings and update indexes.
9. Apply quality gates and progressively expose capabilities.
10. Answer questions using grounded retrieval and citations.

### 6.2 Chunking, knowledge and versioning

Use hierarchical chunking with page/section references and parent-child relationships. Represent knowledge as original document + searchable extracted content + validated knowledge. Extraction does not itself establish truth.

Use immutable document versions, hashes and content comparison. Reuse unchanged sections and reprocess changed sections. Track parser, OCR, model, prompt and embedding versions. Reprocess only affected stages; for example, an embedding change should trigger re-embedding, not repeat OCR. Preserve previous outputs for rollback.

### 6.3 Multimodal and multilingual processing

Use structure-aware processing for text, tables, images, diagrams, charts and screenshots.

Support English, Hindi, Gujarati and additional languages as capabilities mature. Detect language at document, page or section level, including mixed-language content.

**Confirmed embedding strategy: shared multilingual embedding architecture.** A multilingual model maps supported languages into a common semantic vector space. Preserve original text and language metadata, evaluate cross-language retrieval, track model versions/dimensions and re-embed when the model changes.

### 6.4 Storage and workers

- Original files: protected local filesystem/Docker volume initially; S3 later.
- Metadata, extracted text and relationships: PostgreSQL.
- Embeddings: pgvector.
- Java control plane: lifecycle, authorization, workflows and business rules.
- Java workers: conventional extraction using tools such as PDFBox and Apache POI.
- Python workers: specialized OCR/computer vision when justified.

Temporal dispatches durable activities to Java/Python workers; RabbitMQ distributes domain events. Stream small files where appropriate; use authenticated storage references or short-lived signed URLs for large files; verify hashes. Do not place document content in Temporal or RabbitMQ payloads.

Worker outputs use versioned structured contracts validated against JSON Schema. Include document/version/processing IDs, text, sections, tables, images, page refs, worker/model/method, confidence, validation, status, warnings, errors and correlation ID.

### 6.5 Security, provenance and quality

Validate file signatures/MIME and size, malware-scan, sandbox processing, restrict network access and never execute macros/scripts. Treat embedded instructions as untrusted prompt-injection content.

Record source identifiers, uploader, timestamps, hashes, security scan, processing history and verification status. Distinguish verified, unverified and suspicious sources.

Separate technical completion, structural quality, semantic quality and search quality. A document may be searchable before every fact is verified.

### 6.6 Retrieval, availability and citations

Use hybrid SQL, full-text and vector retrieval with fusion, deduplication, ranking and section expansion. Apply authorization before retrieval. Ground answers with document name, page, section and excerpt where possible; distinguish explicit content from interpretation and uncertainty.

Expose capabilities progressively: original available, text extracted, OCR/visual extraction, semantic search and validated knowledge. Supervisor checks that the required capability is available.

### 6.7 Organization, formats and relationships

Use collections/folders, metadata, tags and AI-assisted classification. Store relationships in PostgreSQL using explicit relationships such as `VERSION_OF`, `ATTACHMENT_OF`, `RELATED_TO`, `DERIVED_FROM`, `REFERENCES`, `SUPERSEDES` and `BELONGS_TO_COLLECTION`.

Phased formats:
- Initial: PDF, DOCX, TXT, PNG, JPEG.
- Next: XLSX, CSV, PPTX, HTML.
- Later: DOC, XLS, PPT, RTF, TIFF, XML, EPUB.

Use an extensible adapter registry declaring capabilities, versions and isolation requirements.

### 6.8 External ingestion, monitoring and deletion

Support manual uploads, Gmail attachments and authorized integrations. Use provider push/webhooks for fast detection and scheduled reconciliation for missed changes. Handle duplicates, out-of-order events, subscription renewal and rate limits. Gmail notifications indicate changes; fetch message/attachment data through authorized Gmail API.

Use Prometheus, Grafana, OpenTelemetry, Loki, Langfuse and Temporal Web UI. Provide SSE progress, meaningful stages, reconnect/resume and safe cancellation. Avoid misleading percentage estimates.

Deletion immediately blocks retrieval, then propagates to original files, extracted content, chunks, embeddings, caches and derived facts as policy requires. Backups follow separate expiry. Keep only minimal required audit records.

## 7. Email Intelligence architecture

### 7.1 Purpose and provider strategy

Email Intelligence synchronizes email, understands messages and threads, extracts actions, summarizes, drafts replies, manages approval, sends authorized messages, supports search and tracks follow-ups.

**Confirmed provider strategy: Gmail-first with provider abstraction.** Build a common provider-independent interface and Gmail adapter first. Add Outlook/Microsoft Graph and other adapters later. Common capabilities include message, thread, draft, send, label, synchronization and attachment operations. Provider-specific capabilities remain optional rather than forcing identical behavior across providers.

### 7.2 Synchronization

**Confirmed strategy: event-driven synchronization plus scheduled reconciliation.**

Components: Gmail API, Google Cloud Pub/Sub, Integration Gateway, Temporal, RabbitMQ and Spring Scheduler.

A push notification signals mailbox change; it does not carry the full email. Use Gmail history information and authorized API calls to fetch changes. Persist mailbox cursors, renew Gmail watch subscriptions before expiry and perform controlled resynchronization if a history cursor becomes unusable.

**Confirmed granularity: intelligent selective synchronization.** Synchronize metadata for eligible messages; retrieve full content based on relevance, category, preferences and purpose. Recruiter and interview emails receive deeper processing; job alerts can be extracted for matching; promotions may remain metadata-first; personal emails follow privacy settings; spam is excluded from normal processing. Fetch a permitted preview or full content when metadata alone is insufficient.

### 7.3 Classification, priority and thread understanding

**Classification:** hybrid rules + metadata + sender history + preferences + thread context + LLM reasoning. Initial categories: Recruitment, Career Updates, Work, Finance, Personal, Marketing, System and Other. Support multiple labels, confidence and provenance.

**Priority:** hybrid contextual priority engine. Assess urgency and importance separately using deadlines, sender importance, context and preferences. Suggested levels: Critical, High, Medium, Low and None. Record priority, urgency, importance, deadline, action-required, reason and confidence. Do not infer urgency from a keyword alone.

**Thread understanding:** intelligent contextual processing. Maintain participants/roles, chronological messages, summary, questions and answers, commitments, pending actions, deadlines, latest intent and suggested next action. Retrieve relevant messages first and expand context as needed. Avoid duplicate records for follow-ups in existing threads.

### 7.4 Intent and action extraction

Use hybrid deterministic extraction, LLM reasoning, thread context and business validation. Extract intent, requested action, people, organizations, dates, times, deadlines, questions, commitments and follow-ups with confidence and source references. Resolve relative dates using email timestamp and configured timezone; clarify ambiguity rather than inventing dates.

### 7.5 Attachments

**Confirmed strategy: shared Document Intelligence integration.** Email Service detects attachments, validates basic metadata, records relationships and initiates secure processing. Document Intelligence owns malware scanning, extraction, OCR, classification, indexing and knowledge extraction. Career Service can consume job descriptions and resume knowledge. Preserve email and document-version provenance. Treat attachments as untrusted files.

### 7.6 Summarization and reply generation

**Summarization:** intelligent contextual summaries. Use short summaries for routine messages and detailed summaries for important business/recruiter threads. Extract deadlines, decisions and action items, update summaries as threads change and retain source references.

**Reply generation:** hybrid templates + verified memory + thread context + business rules + LLM. Understand request, retrieve verified information, retrieve thread context, generate, validate facts/commitments and present for editing. Never invent personal facts, salary, availability or commitments; ask or use marked placeholders when information is missing/outdated.

**Writing style:** intelligent adaptive style based on recipient, relationship, category, purpose, context and confirmed preferences. Support manual overrides. Examples: recruiter—professional and concise; hiring manager—professional and confident; colleague—friendly; bank—formal; friend—informal. Do not convert a one-off edit into a permanent preference.

### 7.7 Draft lifecycle

**Confirmed strategy: intelligent draft lifecycle management.** Persist drafts in PostgreSQL, maintain version history and synchronize Gmail drafts where applicable.

States include generated, editing, saved, ready for approval, approved, sending and sent, plus rejected, expired, cancelled, failed and unknown. Distinguish internal drafts, Gmail drafts, approved payloads and sent messages. Detect external changes and never silently overwrite user edits. Any change after approval invalidates the approval.

### 7.8 Approval, sending and duplicate prevention

**Approval:** intelligent policy-based approval with full review and editing. Governance owns approval; Email Service owns delivery. Display and validate To/CC/BCC, subject, body, attachments, mailbox and exact payload. Bind approval to user, workflow/task, mailbox, exact payload/hash, version, status and expiry. Email Service independently validates authorization before sending. Any change to content, recipients or attachments requires fresh approval.

**Duplicate prevention:** idempotency keys, unique send-operation IDs, database constraints, persistent states and provider verification. States include `APPROVED`, `SEND_PENDING`, `SENDING`, `SENT`, `UNKNOWN` and `FAILED`. Gmail does not provide a universal exactly-once send guarantee. Reconcile uncertain outcomes before retrying. Target effectively-once business outcomes.

### 7.9 Follow-ups, search and organization

**Follow-ups:** intelligent contextual management. Detect unanswered requests, commitments and expected responses; suggest timing using context and preferences; use Temporal for durable reminders and Spring Scheduler for lightweight checks. Update/cancel reminders when a response arrives. Prepare drafts for approval; a reminder is not permission to send.

**Search:** hybrid SQL + PostgreSQL full-text + pgvector + suitable Gmail search + thread grouping and relevance/recency ranking. Verify facts against original messages. Apply authorization and privacy filters before agent access.

**Organization:** predefined categories + Gmail labels + AI-assisted classification + user-defined rules. Support multiple labels, corrections and optional provider-label synchronization. Maintain an internal categorization model even when provider labels differ.

### 7.10 Privacy, retention and recovery

**Retention:** intelligent configurable lifecycle. Apply separate policies to metadata, full content, attachments, summaries, embeddings/derived knowledge, temporary files and audit records. Local deletion does not automatically delete the original Gmail email. Propagate applicable deletion to content, embeddings, caches and derived knowledge. Backups have separate expiry.

**Recovery:** checkpoints, retries, Temporal, idempotency, circuit breakers and reconciliation. Gmail outage—backoff; missed notification—reconcile; expired watch—renew; invalid history cursor—resync; RabbitMQ outage—retain outbox events; database outage—pause dependent work; expired/revoked OAuth—request reconnection; attachment failure—retry safe stage; uncertain send—verify with Gmail before retry. Keep synchronization, processing and outgoing delivery as separate state machines.

## 8. Cross-cutting architecture

### 8.1 Communication and consistency

- REST for synchronous requests and commands.
- RabbitMQ for asynchronous domain events.
- Temporal for durable workflow orchestration.
- Selective gRPC for justified high-performance internal interfaces.
- SSE for frontend streaming; WebSocket only when bidirectional use is needed.
- Transactional outbox, idempotent consumers, correlation IDs, versioned contracts and DLQ.
- Local transactions within each service; Temporal coordinates Saga-like workflows.
- Never assume exactly-once broker delivery or blindly retry uncertain external actions.

### 8.2 Database ownership

Initially use one PostgreSQL instance with pgvector and service-owned schemas:

- `identity`
- `communication`
- `career`
- `memory`
- `governance`
- `orchestration`
- `llm`
- `notification`

Document-specific tables belong to the Document Intelligence boundary. Services own their tables and migrations. No unrestricted cross-service table updates; use APIs and events. Separate databases later if workload/isolation justifies it.

### 8.3 Contract governance

- OpenAPI for REST.
- JSON Schema + AsyncAPI for events.
- Protocol Buffers for selective gRPC.
- Versioned JSON contracts for agents.
- Version services/contracts independently.
- Prefer additive backward-compatible changes.
- Never silently change field meaning.
- Validate compatibility in CI.
- Preserve compatibility for running Temporal workflows.

### 8.4 Authentication and authorization

Use Spring Security, Google OAuth2 and email/password. Support email verification, password reset, optional MFA, secure HttpOnly/SameSite cookies, CSRF protection and session/device revocation. Google sign-in does not automatically grant Gmail access; Gmail requires separate OAuth scopes and consent.

Use RBAC + ABAC with centralized policy enforcement, default deny, least privilege, service identities, credential isolation and audit. The LLM is never the security authority.

### 8.5 Encryption and secrets

Use TLS in transit and appropriate encryption at rest. AES-256-GCM can protect sensitive application data, with envelope encryption and protected key management. Passwords are hashed using Argon2id or BCrypt, not reversibly encrypted.

Local secrets use protected environment configuration and Git-ignored `.env`; AWS later uses Secrets Manager, IAM roles and KMS. Separate secrets from configuration, restrict service access, rotate credentials and never expose secrets to models or logs.

### 8.6 Privacy-aware model routing

LLM Gateway and Privacy Policy Engine route OpenAI/Ollama based on sensitivity, user preference, task complexity, capability, provider availability, latency and cost. Minimize/redact data before cloud calls. Secrets are never sent to models. If local-only processing is required and Ollama is unavailable, do not silently fall back to cloud.

### 8.7 Data classification and lifecycle

Use policy-driven levels: L0 Public, L1 Internal, L2 Confidential and L3 Restricted. Unknown data defaults conservatively. AI can assist classification but cannot downgrade known restricted content without authorized review. Derived data inherits restrictions.

Retention policies differ for conversations, memory, emails, attachments, documents, workflows, temporary files and audit. Deletion propagates to databases, vectors, storage, caches and derived references as applicable. External-provider deletion is separate from local deletion; backups expire on their own schedule.

### 8.8 Network architecture

Use User Access, Application, Data, Messaging, AI and Integration zones. Locally use Docker Compose networks; expose only frontend/API entry points to the host. Do not expose PostgreSQL, RabbitMQ or Temporal internals publicly. Restrict egress where practical.

For AWS, use public load-balancer entry points, private application/data subnets, security groups and controlled outbound access.

### 8.9 Multi-user readiness and extensibility

Build for single-user use first but include `user_id` ownership on user-owned records and explicit workflow ownership. Scope conversations, memory, OAuth connections, files and background work to the owner. Initially use a shared database with logical isolation; defer SaaS billing and organization administration.

Separate business capabilities from integration adapters. Use Agent Registry and capability/plugin architecture. New integrations should not require redesigning the Supervisor. MCP tools/plugins are not trusted automatically; enforce permissions, argument validation and output handling.

### 8.10 Resource budgets and rate limiting

Apply layered rate limits across Gateway, Supervisor, agents, LLM Gateway and integrations. Use token-bucket/sliding-window policies, per-user/service/tool quotas, provider backoff and circuit breakers.

A Resource and Cost Management capability tracks OpenAI spend/tokens, Ollama concurrency/hardware, agent execution, external API quotas, storage and infrastructure. Estimate, allocate, monitor and safely pause/stop when limits are reached. Enforce in Java and LLM Gateway.

### 8.11 Observability and self-healing

Use OpenTelemetry, Prometheus, Grafana, Loki, Langfuse and Temporal Web UI. Monitor API latency/errors, agent execution, LLM usage/cost, RabbitMQ queues, Temporal failures, database performance, memory retrieval, integrations and OAuth.

Automatically retry or restart safe transient failures. Pause and notify for risky/persistent failures. Use circuit breakers, bulkheads, checkpoints, idempotency and DLQ. Do not perform destructive recovery without authorization. Redact sensitive prompts, email/document content and credentials from telemetry.

### 8.12 Backup and disaster recovery

Initial planning targets: RPO 24 hours and RTO 4 hours (targets, not guarantees). Back up PostgreSQL, file storage, Temporal persistence/configuration, RabbitMQ definitions as needed and protected configuration. Use encrypted off-machine backups and test restoration. Reconcile external actions before replay.

### 8.13 Proactive behavior and scheduling

Use controlled proactive intelligence: monitor permitted sources, detect meaningful changes and notify according to preferences. Avoid noisy notifications. No consequential external action without approval.

Use Spring Scheduler for lightweight periodic tasks and Temporal for durable long-running multi-step workflows. Centralize time zones, execution history, cancellation and duplicate prevention.

## 9. Testing and AI quality assurance

### 9.1 Software tests

Use JUnit 5, Mockito, Testcontainers, REST Assured, React Testing Library, Playwright and Temporal workflow test tooling.

### 9.2 AI evaluations

Maintain versioned datasets for intent recognition, agent routing, tool calls, structured outputs, factual grounding, classification, extraction, summaries, reply quality, privacy, prompt injection and multilingual retrieval.

LLM-as-judge may supplement evaluation but requires clear criteria and human validation. For nondeterministic output, evaluate criteria rather than exact wording.

### 9.3 Critical scenarios

Test duplicate email prevention, uncertain send reconciliation, approval invalidation after edits, unauthorized agent actions, OAuth expiry, missed Gmail notifications, document malware/prompt injection, memory conflicts, deletion propagation, workflow recovery, provider outages and privacy-safe fallback.

### 9.4 Security testing

Use SAST, DAST, dependency, container and secret scanning. Candidate tools: Semgrep, SpotBugs, OWASP Dependency-Check, OWASP ZAP, Trivy and Gitleaks. Include AI-specific prompt-injection and unsafe-tool tests. Critical issues block release; high-severity exceptions require documented approval.

## 10. Deployment and CI/CD

### 10.1 Local deployment

Use Docker Compose on Windows 11. Initial components include React, Spring Boot services, PostgreSQL + pgvector, Temporal, RabbitMQ, Ollama, OpenAI connectivity, protected local file storage and observability components as implementation progresses.

Local workflows cannot execute while the machine and required services are offline. Durable Temporal workflows can resume when infrastructure returns.

### 10.2 CI/CD

Use GitHub Actions for build, unit/integration tests, contract compatibility, security scans, versioned Docker image build/publish, deployment, health checks, smoke tests and rollback.

Maintain Local, Test, Staging and Production configuration/data boundaries, even if early environments share infrastructure.

### 10.3 AWS evolution

Evaluate ECS/Fargate first, with RDS PostgreSQL, S3, Secrets Manager, KMS, ECR, CloudWatch, ALB, VPC private subnets and security groups. Adopt EKS only if Kubernetes is justified by operational needs.

## 11. Implementation roadmap

1. **Platform foundation:** React, Spring Boot, identity, PostgreSQL, conversations, LLM Gateway, OpenAI/Ollama and essential observability.
2. **Email foundation:** Gmail OAuth2, provider abstraction, mailbox sync, email/thread persistence and inbox.
3. **Email Intelligence:** classification, priority, thread understanding, intent extraction, summaries and document attachment integration.
4. **Reply and approval:** adaptive reply generation, persistent drafts, versioning, Governance integration, exact-payload approval, sending and duplicate prevention.
5. **Document Intelligence:** secure ingestion, extraction, OCR, chunking, full-text/vector search, multilingual retrieval, grounded answers, versioning and deletion.
6. **Career Intelligence:** resume management, permitted job-source adapters, normalization, matching, application preparation, approval and tracking.
7. **Advanced orchestration:** Supervisor planning, Agent Registry, Temporal/RabbitMQ workflows, proactive reminders, memory lifecycle, resource budgets and AI evaluations.
8. **Cloud migration:** AWS infrastructure, managed database/object storage, secrets, CI/CD, backups and production monitoring.

## 12. Key risks and mitigations

| Risk | Mitigation |
|---|---|
| LLM hallucination | Grounding, validation, confidence and human review |
| Prompt injection in emails/documents | Treat external content as untrusted; isolate instructions and tools |
| Duplicate external actions | Idempotency, state tracking and provider reconciliation |
| Provider outage | Backoff, circuit breakers and privacy-safe fallback |
| Workflow loss | Temporal durable execution and checkpoints |
| Event loss | Transactional outbox and idempotent consumers |
| Unauthorized action | Independent Java policy enforcement and payload-bound approval |
| Sensitive data exposure | Encryption, redaction, least privilege and privacy-aware routing |
| Memory conflict | Provenance, source authority and confirmation |
| Excessive complexity | Incremental delivery and justified service extraction |
| Integration restrictions | Official/permitted APIs; never bypass access controls or terms |
| Retrieval errors | Hybrid search and verification against authoritative sources |
| Unsafe recovery | Reconcile uncertain actions and require intervention where necessary |

## 13. Decisions register

### Platform and orchestration

- Chat-based interface with long-term memory.
- Hybrid OpenAI API and Ollama.
- Local-first deployment with AWS later.
- Hybrid hierarchical multi-agent architecture.
- LLM reasoning with Java-controlled execution.
- Stateless Supervisor with external state management.
- Temporal for durable workflows; RabbitMQ for events.
- Intelligent planning, routing, concurrency and recovery.
- Versioned structured agent contracts.
- Context-aware clarification and shared memory across independent conversations.
- Full review and editing for consequential actions.
- Controlled proactive behavior and hybrid scheduling.
- Single-user first, multi-user ready.
- PostgreSQL + pgvector with service-owned schemas.
- React.js, Java 21 and Spring Boot.
- Custom LLM Gateway and privacy-aware model routing.

### Document Intelligence

- Hybrid parsers, OCR, AI extraction and validation.
- Hierarchical structure-aware chunking.
- Original document + searchable content + validated knowledge.
- Immutable versioning and incremental processing.
- Temporal workflows and RabbitMQ events.
- Intelligent model routing and recovery.
- Structure-aware multimodal processing.
- Source-grounded answers with citations.
- Hybrid SQL, full-text and vector retrieval.
- Context-aware document authorization.
- Policy-based deletion and provenance.
- Confidence-based fact validation.
- Workload-aware scheduling.
- Multi-level duplicate detection.
- Defense-in-depth document security.
- Hybrid local/object storage.
- Java control plane and specialized Python workers when justified.
- Secure worker transfer and versioned contracts.
- SSE progress and progressive availability.
- Version-aware reprocessing.
- Authorized external ingestion and reconciliation.
- Hybrid organization and relational document relationships.
- Extensible format adapters.
- Multilingual processing and shared multilingual embeddings.

### Email Intelligence

- Gmail-first with provider abstraction.
- Event-driven synchronization plus scheduled reconciliation.
- Intelligent selective synchronization.
- Hybrid classification.
- Contextual priority and urgency.
- Intelligent thread understanding.
- Hybrid intent and action extraction.
- Shared Document Intelligence for attachments.
- Intelligent contextual summaries.
- Hybrid reply generation.
- Adaptive writing style.
- Intelligent draft lifecycle and versioning.
- Full review with policy-based approval.
- Duplicate prevention and reconciliation.
- Contextual follow-ups and reminders.
- Hybrid email search.
- Hybrid organization and labeling.
- Configurable privacy and retention.
- Intelligent resilient recovery.

## 14. Detailed design deliverables still required

1. Service-level component diagrams and deployment topology.
2. Database ERDs and table definitions per service.
3. REST API specifications and OpenAPI documents.
4. RabbitMQ event schemas and AsyncAPI definitions.
5. Agent contract JSON Schemas and compatibility policy.
6. Temporal workflow and activity specifications.
7. Gmail OAuth scopes and permission matrix.
8. Approval state machine and exact-payload validation specification.
9. Document processing worker contracts.
10. Memory data model, provenance and retrieval ranking specification.
11. Threat model and security test plan.
12. Docker Compose and AWS infrastructure specifications.
13. CI/CD pipeline and environment configuration.
14. Backup, disaster recovery and operational runbooks.
15. AI evaluation datasets and quality thresholds.

## 15. Final architectural principles

- Supervisor decides what work is needed; domain services own business behavior.
- Temporal owns durable workflow execution; services own business state.
- RabbitMQ distributes events; it does not replace workflow orchestration.
- PostgreSQL owns authoritative records; embeddings improve retrieval.
- Memory is shared selectively; conversation histories remain independent.
- Document Intelligence owns document processing; other domains consume its capabilities.
- Email Intelligence owns email workflows; provider adapters translate provider-specific APIs.
- Governance owns approval; the business service validates and executes the approved action.
- LLMs propose; Java enforces authorization and business rules.
- External actions are never blindly retried when their outcome is uncertain.
- Privacy policy overrides model convenience.
- Build incrementally, preserve contract boundaries and introduce infrastructure only when justified.

**End of consolidated architecture baseline.**
