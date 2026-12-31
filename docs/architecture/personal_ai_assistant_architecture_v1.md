# Personal AI Assistant Platform

## Software Architecture & Technical Design Document

**Document version:** 1.0\
**Status:** Architecture baseline / proposal\
**Architecture style:** Microservices, multi-agent AI, hybrid
event-driven\
**Backend:** Java 21, Spring Boot, Spring AI\
**Frontend:** React.js\
**Initial deployment:** Local development on Windows 11\
**Future deployment:** AWS

------------------------------------------------------------------------

## 1. Executive summary

The goal is to build a production-grade personal AI assistant that
understands natural-language requests, coordinates specialized AI
agents, interacts with external services, maintains useful long-term
memory, and executes approved actions.

The initial product scope focuses on two major capabilities:

1.  **Intelligent email management**
    -   Read and summarize emails.
    -   Classify incoming messages.
    -   Identify recruiter communications.
    -   Generate context-aware replies.
    -   Send emails after user approval.
2.  **Intelligent job search and application management**
    -   Discover suitable job opportunities.
    -   Match jobs against the user's professional profile.
    -   Rank opportunities by relevance.
    -   Prepare application details.
    -   Submit applications after approval.
    -   Track applications and recruiter responses.

The architecture should support future capabilities without requiring a
fundamental redesign.

### 1.1 Core architectural principle

> **LLMs reason and plan. Java services enforce business rules and
> security. Temporal manages durable execution. The user controls
> consequential actions.**

This separation prevents AI-generated decisions from bypassing
authorization, business policies, or approval requirements.

### 1.2 Product goals

-   Chat-based interaction similar to ChatGPT.
-   Long-term intelligent memory.
-   Multi-agent collaboration.
-   Hybrid cloud and local LLM support.
-   Proactive background workflows.
-   Human approval for consequential actions.
-   Resilient execution and recovery.
-   Secure external integrations.
-   Extensible architecture.

------------------------------------------------------------------------

## 2. Architecture decisions

The following decisions establish the current architecture baseline.

  Area                   Selected approach
  ---------------------- ----------------------------------------------
  Interaction            Chat-based
  Memory                 Long-term intelligent memory
  LLM providers          OpenAI API and Ollama
  Model routing          Intelligent routing with fallback
  Deployment             Local first, AWS later
  Agent architecture     Multi-agent
  Agent autonomy         Hybrid autonomy
  Integrations           Direct APIs and MCP
  Memory management      Hybrid automatic and approval-based updates
  Application behavior   Reactive and proactive
  Conversations          Multiple independent conversations
  Orchestration          Intelligent planning and durable workflows
  Failure handling       Resilient execution
  Permissions            Dynamic permissions
  Frontend               React.js
  Authentication         Google OAuth2 and email/password
  Database               PostgreSQL with pgvector
  Workflow engine        Temporal
  Message broker         RabbitMQ
  File storage           Hybrid local/object storage
  Observability          Application and AI observability
  Testing                Comprehensive testing
  Project structure      Microservices
  Communication          REST, selective gRPC, asynchronous messaging
  Event architecture     Hybrid event-driven
  API entry point        API Gateway and BFF
  Agent coordination     Hybrid hierarchy
  Product scope          Production-grade personal platform

These decisions are a baseline and should be validated against detailed
requirements, operational complexity, and provider capabilities before
implementation.

------------------------------------------------------------------------

## 3. High-level system architecture

The platform is organized into six logical layers.

### 3.1 Presentation layer

React.js application containing:

-   Chat interface.
-   Dashboard.
-   Email management.
-   Job discovery.
-   Application tracker.
-   Approval center.
-   Notifications.
-   User preferences.
-   Agent execution history.

### 3.2 API access layer

**API Gateway:** Spring Cloud Gateway.

Responsibilities:

-   Request routing.
-   Authentication enforcement.
-   Rate limiting.
-   Request correlation.
-   Traffic controls.

**Backend for Frontend (BFF):** Spring Boot.

Responsibilities:

-   Dashboard aggregation.
-   Chat APIs.
-   Approval APIs.
-   Frontend-specific response formatting.
-   Notification retrieval.
-   Streaming integration.

### 3.3 Application services

  Service                    Responsibility
  -------------------------- --------------------------------------------------
  Identity Service           Authentication, OAuth connections, authorization
  AI Orchestration Service   Supervisor and agent coordination
  LLM Gateway                Model selection and provider abstraction
  Email Service              Email synchronization and actions
  Job Service                Job discovery, normalization and matching
  Application Service        Application preparation, approval and tracking
  Memory Service             Long-term and semantic memory
  Notification Service       Alerts and summaries

### 3.4 Execution and integration layer

-   Temporal workflow engine.
-   RabbitMQ message broker.
-   Gmail API.
-   Job-source adapters.
-   MCP integrations.
-   External LLM providers.

### 3.5 Data layer

-   PostgreSQL.
-   pgvector.
-   Local or object document storage.
-   Audit records.
-   Conversation history.

### 3.6 Observability layer

-   Prometheus.
-   Grafana.
-   OpenTelemetry.
-   Loki.
-   Langfuse.
-   Temporal Web UI.

### 3.7 Logical architecture diagram

``` mermaid
flowchart TB
    U[User]
    FE[React.js Frontend]
    GW[Spring Cloud Gateway]
    BFF[Spring Boot BFF]

    subgraph SERVICES[Application Services]
        ID[Identity Service]
        AI[AI Orchestration Service]
        LLM[LLM Gateway]
        EMAIL[Email Service]
        JOB[Job Service]
        APP[Application Service]
        MEM[Memory Service]
        NOTIFY[Notification Service]
    end

    subgraph EXECUTION[Execution Layer]
        TEMP[Temporal]
        MQ[RabbitMQ]
        MCP[MCP Integrations]
    end

    subgraph DATA[Data Layer]
        DB[(PostgreSQL + pgvector)]
        FS[Document Storage]
    end

    subgraph EXTERNAL[External Providers]
        OPENAI[OpenAI API]
        OLLAMA[Ollama]
        GMAIL[Gmail API]
        JOBSRC[Permitted Job Sources]
    end

    U --> FE
    FE --> GW
    GW --> BFF
    BFF --> SERVICES

    AI --> LLM
    AI --> MEM
    AI --> TEMP

    EMAIL --> GMAIL
    JOB --> JOBSRC
    APP --> JOB

    SERVICES <--> MQ
    SERVICES --> DB
    MEM --> FS

    LLM --> OPENAI
    LLM --> OLLAMA
    SERVICES --> MCP
    TEMP --> SERVICES
```

This is a logical view. Physical deployment boundaries and database
ownership must be refined during detailed design.

------------------------------------------------------------------------

## 4. Multi-agent architecture

### 4.1 Agent model

The platform follows a **hybrid hierarchical multi-agent model**.

The Supervisor Agent coordinates specialized agents. Agents may
collaborate through controlled service interfaces, events, and durable
workflows.

### 4.2 Supervisor Agent

Responsibilities:

-   Understand user intent.
-   Identify the requested outcome.
-   Determine task complexity.
-   Retrieve relevant context.
-   Create execution plans.
-   Select specialized agents.
-   Coordinate task execution.
-   Monitor progress.
-   Combine results.
-   Communicate results to the user.

### 4.3 Email Agent

Responsibilities:

-   Understand incoming emails.
-   Classify messages.
-   Extract important information.
-   Identify recruiter communications.
-   Retrieve relevant professional context.
-   Generate email drafts.
-   Request approval before sending.

### 4.4 Job Discovery Agent

Responsibilities:

-   Discover opportunities from permitted sources.
-   Normalize job descriptions.
-   Remove duplicate listings.
-   Extract job requirements.
-   Store discovered opportunities.

### 4.5 Job Matching Agent

Responsibilities:

-   Retrieve relevant resume information.
-   Compare skills and experience.
-   Evaluate job requirements.
-   Calculate matching scores.
-   Explain strengths and gaps.
-   Rank opportunities.

### 4.6 Application Agent

Responsibilities:

-   Prepare application information.
-   Select appropriate resume versions.
-   Prepare application responses.
-   Validate required fields.
-   Request user approval.
-   Submit approved applications through supported integrations.
-   Record application outcomes.

### 4.7 Memory Agent

Responsibilities:

-   Retrieve relevant memories.
-   Extract useful information.
-   Validate conflicting facts.
-   Update memory records.
-   Identify outdated information.
-   Provide context to other agents.

### 4.8 Agent execution principles

Every agent must have:

-   Clearly defined responsibilities.
-   Restricted tool access.
-   Explicit input/output contracts.
-   Defined permissions.
-   Error-handling policies.
-   Execution tracing.
-   Access only to relevant memory.

Agents must not grant themselves permissions or bypass approval
requirements.

Specialized agents are logical AI capabilities and do not necessarily
need to be independently deployed microservices. For example, Job
Discovery and Job Matching agents may initially run within the Job
Service boundary.

------------------------------------------------------------------------

## 5. AI orchestration architecture

The AI Orchestration Service is the central reasoning and coordination
component.

### 5.1 Request lifecycle

1.  Receive the user request.
2.  Identify intent.
3.  Retrieve conversation context.
4.  Retrieve relevant long-term memory.
5.  Determine task complexity.
6.  Create an execution plan.
7.  Select appropriate agents.
8.  Start or continue the required workflow.
9.  Collect agent results.
10. Validate results.
11. Present the response.

### 5.2 Separation of responsibilities

  Component               Responsibility
  ----------------------- -----------------------------------------
  Supervisor Agent        Intent interpretation and planning
  Workflow Orchestrator   Execution dependencies and coordination
  Temporal                Durable execution and recovery
  Specialized Agents      Domain-specific reasoning
  Java Services           Business rules and validation
  Permission Service      Authorization enforcement
  LLM Gateway             Model selection and invocation

The LLM should not own workflow state or independently determine whether
a consequential action is authorized.

### 5.3 Parallel and sequential execution

Independent tasks should run in parallel. Dependent tasks should execute
sequentially.

``` text
User Request
    |
Supervisor
    |
Execution Plan
    |
    +---- Email Analysis
    |
    +---- Job Discovery
               |
          Job Matching
               |
       Application Preparation
               |
          User Approval
               |
       Application Submission
```

------------------------------------------------------------------------

## 6. LLM Gateway and model routing

### 6.1 Supported providers

-   OpenAI API.
-   Ollama.

The LLM Gateway provides a common interface for all model providers.

### 6.2 Routing criteria

The router evaluates:

-   Task complexity.
-   Data sensitivity.
-   Model capabilities.
-   Provider availability.
-   Latency.
-   Cost.
-   Context-window requirements.

### 6.3 Example routing

  Task                          Preferred approach
  ----------------------------- ---------------------------
  Email classification          Local model
  Simple summarization          Local model
  Complex reasoning             OpenAI
  Sensitive document analysis   Local model
  Job matching                  Embeddings plus reasoning
  Complex planning              OpenAI

### 6.4 Fallback behavior

If the selected provider fails:

1.  Detect the failure.
2.  Determine whether it is temporary.
3.  Check fallback model capabilities.
4.  Validate privacy requirements.
5.  Retry or switch providers.
6.  Record the fallback event.

A provider failure must never cause sensitive information to be sent to
an unauthorized alternative provider.

------------------------------------------------------------------------

## 7. Memory architecture

### 7.1 Memory layers

**Structured memory** stores verified information, such as:

-   Professional experience.
-   Skills.
-   Career goals.
-   Job preferences.
-   Preferred locations.

**Episodic memory** stores historical activities, such as:

-   Conversations.
-   Recruiter communications.
-   Interview outcomes.
-   Job applications.
-   Previous workflow results.

**Semantic memory** stores embeddings and searchable references, such
as:

-   Resume sections.
-   Project descriptions.
-   Interview preparation documents.
-   Relevant historical context.

### 7.2 Memory lifecycle

1.  Extract useful information.
2.  Validate the information.
3.  Check for conflicts.
4.  Update structured records where appropriate.
5.  Generate embeddings when useful.
6.  Retrieve relevant memories when needed.
7.  Archive or expire outdated information.
8.  Allow corrections.

Automatically save suitable low-risk information. Ask for confirmation
before saving sensitive information or making important
professional-profile changes.

### 7.3 Conversation and memory separation

These are three different concepts:

-   **Conversation:** What the user discussed.
-   **Memory:** What should be retained across conversations.
-   **Business record:** What actually happened.

For example, generating an application draft does not mean an
application was submitted.

------------------------------------------------------------------------

## 8. Database architecture

### 8.1 Database

PostgreSQL with pgvector.

Initially, use one PostgreSQL server with logically separated schemas
and service ownership.

### 8.2 Proposed data organization

  Schema         Data
  -------------- --------------------------------------------
  identity       Users, authentication and permissions
  conversation   Conversations and messages
  email          Email metadata, drafts and actions
  jobs           Job listings and matching results
  application    Applications and approvals
  memory         Facts, preferences and embeddings
  workflow       Workflow references and execution metadata
  audit          Authorization and activity records

### 8.3 Data ownership

Each microservice owns its data. Services should not freely query
another service's tables.

Use APIs and events for cross-service communication.

### 8.4 Vector search

Use pgvector for:

-   Resume similarity.
-   Job-description similarity.
-   Semantic document retrieval.
-   Relevant historical context.

Vector embeddings complement structured records; they do not replace
original business data.

------------------------------------------------------------------------

## 9. Email management workflow

### 9.1 Integration

Use Gmail API with OAuth2.

Start with read-only permissions. Add compose and send permissions when
the approval workflow is implemented.

### 9.2 Workflow

``` text
Gmail API
    |
Email Synchronization
    |
Email Classification
    |
Intent Extraction
    |
Memory Retrieval
    |
Response Generation
    |
Draft Validation
    |
User Approval
    |
Email Sending
    |
Activity Recording
```

### 9.3 Email security

-   Treat incoming email content as untrusted input.
-   Prevent prompt injection.
-   Restrict tool access.
-   Validate recipients.
-   Validate message content.
-   Require approval before sending.
-   Record send results.
-   Prevent duplicate sends.

------------------------------------------------------------------------

## 10. Job discovery and application workflow

### 10.1 Job discovery

Collect opportunities through official or otherwise permitted
integrations. Do not assume a job portal exposes unrestricted APIs.

### 10.2 Job normalization

Convert source-specific listings into a common representation:

-   Job title.
-   Company.
-   Location.
-   Experience requirements.
-   Skills.
-   Compensation, when available.
-   Job description.
-   Source URL.
-   Posting date.
-   Source identifier.

### 10.3 Job matching

Evaluate:

-   Technical skill alignment.
-   Experience alignment.
-   Role alignment.
-   Location preferences.
-   Compensation preferences.
-   Seniority.
-   Other user-defined preferences.

Display both a score and an explanation.

### 10.4 Application lifecycle

``` text
Discovered
    |
Normalized
    |
Matched
    |
Ranked
    |
Selected
    |
Application Prepared
    |
Awaiting Approval
    |
Approved
    |
Submitted
    |
Tracked
```

The system must distinguish between prepared, approved, submitted and
confirmed application states.

Only supported application channels should be automated.

------------------------------------------------------------------------

## 11. Workflow orchestration and messaging

### 11.1 Temporal

Temporal manages:

-   Durable workflows.
-   Long-running execution.
-   Retry policies.
-   Timers.
-   Checkpoints.
-   Recovery.
-   Human approval pauses.

### 11.2 RabbitMQ

RabbitMQ distributes asynchronous events between services.

Example events:

-   `EmailReceived`
-   `EmailClassified`
-   `JobDiscovered`
-   `JobMatched`
-   `ApprovalRequested`
-   `ApplicationSubmitted`
-   `WorkflowFailed`

### 11.3 REST and gRPC

Use REST for most immediate operations. Use gRPC selectively where
internal communication requirements justify it.

### 11.4 Real-time communication

-   SSE for streaming assistant responses.
-   WebSocket when bidirectional real-time communication is needed.

### 11.5 Reliability patterns

-   Transactional Outbox.
-   Idempotent Consumers.
-   Correlation IDs.
-   Event Versioning.
-   Dead-Letter Handling.
-   Exponential Backoff.
-   Workflow Checkpoints.

Do not blindly retry consequential actions when the external result is
uncertain.

------------------------------------------------------------------------

## 12. Security architecture

### 12.1 Authentication

Use Spring Security.

Supported login methods:

-   Google OAuth2.
-   Email and password.

### 12.2 Authorization

Implement least-privilege permissions. Each agent receives only the
tools and permissions required for its responsibilities.

### 12.3 Approval policy

Require approval for:

-   Sending emails.
-   Submitting job applications.
-   Updating professional profiles.
-   Deleting information.
-   Changing connected-account permissions.

### 12.4 Secrets

Protect:

-   OAuth refresh tokens.
-   API keys.
-   Database credentials.
-   External service credentials.

Use encrypted storage and secure secret management.

### 12.5 Audit

Record:

-   User actions.
-   Agent actions.
-   Tool invocations.
-   Approval decisions.
-   External API results.
-   Workflow outcomes.

### 12.6 Security principles

-   Never trust LLM output as authorization.
-   Validate every tool input.
-   Treat external content as untrusted.
-   Protect sensitive information.
-   Enforce access controls at service boundaries.
-   Keep approval records tied to the exact action being approved.

------------------------------------------------------------------------

## 13. API Gateway and BFF

### 13.1 API Gateway

Technology: Spring Cloud Gateway.

Responsibilities:

-   Request routing.
-   Authentication enforcement.
-   Rate limiting.
-   TLS termination.
-   Request correlation.
-   Traffic controls.

### 13.2 Backend for Frontend

Technology: Spring Boot.

Responsibilities:

-   Dashboard aggregation.
-   Chat APIs.
-   Approval APIs.
-   Frontend-specific response formatting.
-   Notification retrieval.
-   Streaming integration.

The BFF prevents the React application from coordinating every
microservice independently.

------------------------------------------------------------------------

## 14. File and document management

### 14.1 Storage

Use hybrid storage:

-   Local or object storage for original files.
-   PostgreSQL for metadata and references.
-   Extracted text for retrieval.
-   pgvector for semantic search.

### 14.2 Supported documents

-   PDF.
-   DOCX.
-   TXT.
-   Other relevant document formats.

### 14.3 Document processing

``` text
Upload
  |
File Validation
  |
Original File Storage
  |
Text Extraction
  |
Content Processing
  |
Embedding Generation
  |
PostgreSQL + pgvector
  |
Semantic Retrieval
```

Support document versioning and access control.

------------------------------------------------------------------------

## 15. Observability and monitoring

### 15.1 Technology

  Capability            Technology
  --------------------- -------------------------
  Metrics               Micrometer + Prometheus
  Dashboards            Grafana
  Distributed tracing   OpenTelemetry
  Logs                  Loki
  AI tracing            Langfuse
  Workflow monitoring   Temporal Web UI

### 15.2 Monitoring metrics

**Application** - API latency. - Error rate. - CPU and memory.

**AI** - Token usage. - Model latency. - Provider failures. - Fallback
frequency. - Tool-call success. - Model cost.

**Agents** - Execution duration. - Success and failure. - Agent
invocation count.

**Workflows** - Execution duration. - Retry count. - Failure rate. -
Pending approvals. - Recovery status.

Sensitive prompts and responses should be redacted or excluded from logs
by default.

------------------------------------------------------------------------

## 16. Testing strategy

Use comprehensive testing.

  Testing layer       Technology / approach
  ------------------- -------------------------------------------
  Unit tests          JUnit 5, Mockito
  Integration tests   Testcontainers
  API tests           REST Assured
  Frontend tests      React Testing Library
  End-to-end tests    Playwright
  Workflow tests      Temporal testing tools
  AI evaluations      Prompt and response evaluations
  Agent testing       Tool selection and permission tests
  Security tests      OAuth, authorization and prompt injection
  Resilience tests    Failure simulation and recovery tests

Important scenarios:

-   Duplicate email prevention.
-   Duplicate application prevention.
-   Unauthorized agent actions.
-   Incorrect model outputs.
-   External provider outages.
-   Workflow recovery after restart.
-   Memory conflicts.
-   Prompt injection attempts.

------------------------------------------------------------------------

## 17. Deployment architecture

### 17.1 Phase 1: Local

Environment: Windows 11.

Components:

-   React.js frontend.
-   Java Spring Boot services.
-   PostgreSQL with pgvector.
-   Temporal.
-   RabbitMQ.
-   Ollama.
-   OpenAI API connectivity.
-   Local document storage.
-   Docker Compose for infrastructure.

### 17.2 Phase 2: Production readiness

-   Containerization.
-   CI/CD.
-   Automated testing.
-   Backup and recovery.
-   Security hardening.
-   Performance testing.
-   Centralized monitoring.

### 17.3 Phase 3: AWS

  Requirement           Potential AWS service
  --------------------- -----------------------
  Application hosting   ECS or EKS
  Database              RDS PostgreSQL
  File storage          S3
  Monitoring            CloudWatch
  Secrets               Secrets Manager
  Notifications         SNS
  Container registry    ECR

Choose ECS or EKS based on actual operational requirements rather than
introducing Kubernetes unnecessarily.

------------------------------------------------------------------------

## 18. Implementation roadmap

### Phase 1: Platform foundation

-   React application.
-   Spring Boot backend foundation.
-   Authentication.
-   PostgreSQL.
-   Conversation management.
-   LLM Gateway.
-   OpenAI integration.
-   Ollama integration.
-   Basic observability.

**Deliverable:** Working conversational AI platform.

### Phase 2: Email assistant

-   Gmail OAuth.
-   Email synchronization.
-   Email classification.
-   Summarization.
-   Reply drafting.
-   Approval center.
-   Email sending.
-   Email history.

**Deliverable:** Intelligent email management.

### Phase 3: Job intelligence

-   Resume management.
-   Document extraction.
-   Job-source integrations.
-   Job normalization.
-   Job matching.
-   Ranking.
-   Job dashboard.

**Deliverable:** Intelligent job discovery and matching.

### Phase 4: Application automation

-   Application preparation.
-   Application validation.
-   Approval workflow.
-   Supported submission integration.
-   Application tracker.
-   Recruiter response tracking.

**Deliverable:** End-to-end application management.

### Phase 5: Advanced AI platform

-   Multi-agent collaboration.
-   Temporal workflows.
-   RabbitMQ events.
-   Intelligent memory.
-   Resilient execution.
-   Advanced AI evaluation.
-   Proactive notifications.

**Deliverable:** Reliable proactive AI assistant.

### Phase 6: AWS deployment

-   Cloud infrastructure.
-   CI/CD.
-   Managed database.
-   Object storage.
-   Secret management.
-   Monitoring.
-   Backup and recovery.

**Deliverable:** Production cloud deployment.

------------------------------------------------------------------------

## 19. Architectural risks and mitigations

  -----------------------------------------------------------------------
  Risk                                Mitigation
  ----------------------------------- -----------------------------------
  LLM hallucinations                  Output validation and evaluations

  Prompt injection                    Treat external content as untrusted

  Duplicate actions                   Idempotency and result verification

  Provider outages                    Intelligent fallback and retries

  Lost workflow progress              Temporal persistence

  Event loss                          Transactional Outbox

  Sensitive data exposure             Encryption and redaction

  Unauthorized actions                Java-side permission enforcement

  Excessive infrastructure            Incremental deployment

  External API limitations            Provider adapters and permitted
                                      integrations

  Memory inaccuracies                 Validation and correction
                                      mechanisms
  -----------------------------------------------------------------------

------------------------------------------------------------------------

## 20. Key architectural principles

1.  Business logic must remain independent of the LLM provider.
2.  Agents must have clearly defined responsibilities.
3.  Authorization must be enforced by Java services.
4.  Human approval must protect consequential actions.
5.  Temporal must own durable workflow execution.
6.  RabbitMQ must distribute asynchronous business events.
7.  PostgreSQL must remain the source of truth for structured business
    data.
8.  Vector search must complement, not replace, original records.
9.  External integrations must be replaceable through adapters.
10. Observability and security must be included from the beginning.
11. Microservices must have clear ownership boundaries.
12. Infrastructure complexity must grow only when justified.

------------------------------------------------------------------------

## 21. Future architecture considerations

Potential future capabilities:

-   Calendar and interview scheduling.
-   Meeting preparation.
-   Personal knowledge assistant.
-   Document intelligence.
-   Additional external integrations.
-   Voice interaction.
-   More specialized agents.
-   Advanced analytics and productivity reporting.

These capabilities should be added incrementally without weakening core
security and orchestration.

------------------------------------------------------------------------

## 22. Conclusion

The proposed architecture establishes a foundation for a reliable,
intelligent and extensible personal AI assistant.

The combination of Java, Spring Boot, Spring AI, OpenAI, Ollama,
PostgreSQL, Temporal and React provides a strong foundation.

The system will combine:

-   Natural-language interaction.
-   Intelligent multi-agent collaboration.
-   Long-term memory.
-   Secure external integrations.
-   Human-controlled automation.
-   Durable workflow execution.
-   Resilient operations.
-   Comprehensive observability.

The initial implementation will focus on email management and job
discovery, then progressively expand into automated application
management and other personal-assistant capabilities.

**Next design activity:** Detailed architecture of the AI Orchestration
Service, including Supervisor Agent responsibilities, agent contracts,
planning, tool execution, memory retrieval, permission checks and
Temporal integration.

------------------------------------------------------------------------

## Document status and scope

This document is the **Version 1.0 architecture baseline**, not a
complete implementation specification.

The following artifacts will be produced during detailed design:

-   Service-level architecture and deployment boundaries.
-   API contracts and event schemas.
-   Database entity relationship diagrams.
-   Detailed sequence diagrams.
-   OAuth scopes and permission matrix.
-   Temporal workflow definitions.
-   Infrastructure sizing and configuration.
-   CI/CD and environment strategy.
-   Threat model and security test plan.
