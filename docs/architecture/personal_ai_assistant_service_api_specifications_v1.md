# Personal AI Assistant — Service-Level API Specifications

**Version:** 1.0  
**Status:** Proposed API contract baseline  
**API style:** REST/JSON, OpenAPI-compatible  
**Base path:** `/api/v1`  
**Internal messaging:** RabbitMQ with versioned event schemas  
**Workflow orchestration:** Temporal  
**Frontend streaming:** Server-Sent Events (SSE)

> This document defines proposed service-level APIs and contract conventions. It is not a complete generated OpenAPI YAML. Exact schemas, enums, pagination limits and security scopes should be finalized in implementation design.

## 1. API design standards

### 1.1 Resource and naming conventions

- Use nouns for resource paths and HTTP methods for operations.
- Use plural resource names.
- Use UUIDs for internal resource identifiers.
- Use ISO-8601 UTC timestamps (`2026-12-31T09:30:00Z`).
- Use JSON request and response bodies.
- Use `application/json` unless streaming or file transfer requires another content type.
- Use `/api/v1` for public REST APIs.
- Keep provider-specific API details behind adapters.
- Use pagination for collections.
- Use stable error codes separate from human-readable messages.

### 1.2 Common headers

| Header | Purpose |
|---|---|
| `Authorization` | Authenticated bearer/session context as configured |
| `Content-Type` | `application/json` |
| `Accept` | Response representation |
| `X-Correlation-ID` | Trace a request across services |
| `Idempotency-Key` | Deduplicate supported create/execute operations |
| `If-Match` | Optional optimistic concurrency/version check |
| `traceparent` | W3C trace context |

Browser authentication is session-cookie based in the selected architecture. Cookie-authenticated state-changing requests must use CSRF protection. Internal service calls use authenticated service identities; do not forward user cookies as service authentication.

### 1.3 Standard response envelope

Successful resource response:

```json
{
  "data": {
    "id": "uuid",
    "status": "active"
  },
  "meta": {
    "correlationId": "uuid",
    "timestamp": "2026-12-31T09:30:00Z"
  }
}
```

Collection response:

```json
{
  "data": [],
  "meta": {
    "nextCursor": null,
    "hasMore": false,
    "correlationId": "uuid"
  }
}
```

Error response:

```json
{
  "error": {
    "code": "VALIDATION_FAILED",
    "message": "The request contains invalid fields.",
    "details": [
      {
        "field": "to",
        "reason": "At least one valid recipient is required."
      }
    ],
    "correlationId": "uuid"
  }
}
```

Do not return stack traces, secrets, internal prompts or sensitive provider responses.

### 1.4 HTTP status conventions

| Status | Meaning |
|---|---|
| 200 | Successful retrieval/update/action |
| 201 | Resource created |
| 202 | Accepted for asynchronous processing |
| 204 | Successful operation with no response body |
| 400 | Invalid request |
| 401 | Unauthenticated |
| 403 | Authenticated but unauthorized |
| 404 | Resource not found or not visible to caller |
| 409 | State conflict, duplicate or version conflict |
| 410 | Expired resource/approval |
| 422 | Semantically invalid request |
| 429 | Rate limit exceeded |
| 502/503 | Provider or dependent service unavailable |
| 504 | Dependency timeout |

### 1.5 Pagination and filtering

Use cursor pagination for high-volume resources:

`?limit=50&cursor=<opaque-cursor>`

Support bounded limits and stable ordering. Do not expose raw database offsets for large email/event collections.

### 1.6 Versioning and compatibility

- Public REST APIs use `/api/v1`.
- Version event and agent contracts independently.
- Prefer additive changes.
- Do not silently change field meaning.
- Deprecate old versions with a transition window.
- Validate compatibility in CI.
- Preserve compatibility for active Temporal workflows.

---

# 2. Identity Service APIs

## 2.1 Authentication

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/v1/auth/register` | Create email/password account |
| POST | `/api/v1/auth/login` | Authenticate |
| POST | `/api/v1/auth/logout` | Revoke current session |
| POST | `/api/v1/auth/password/forgot` | Start password reset |
| POST | `/api/v1/auth/password/reset` | Complete password reset |
| POST | `/api/v1/auth/email/verify` | Verify email |
| GET | `/api/v1/auth/oauth/google/start` | Start Google sign-in |
| GET | `/api/v1/auth/oauth/google/callback` | Handle OAuth callback |
| GET | `/api/v1/auth/me` | Current user and session context |

Example registration request:

```json
{
  "email": "user@example.com",
  "password": "user-supplied-secret",
  "displayName": "Example User"
}
```

Never echo passwords or tokens in responses or logs.

## 2.2 Session and device management

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/sessions` | List active sessions |
| DELETE | `/api/v1/sessions/{sessionId}` | Revoke a session |
| GET | `/api/v1/devices` | List known devices |
| DELETE | `/api/v1/devices/{deviceId}` | Revoke device access |
| POST | `/api/v1/auth/mfa/enroll` | Begin MFA enrollment |
| POST | `/api/v1/auth/mfa/verify` | Verify MFA setup |
| DELETE | `/api/v1/auth/mfa/{methodId}` | Remove MFA method |

Authorization: authenticated user may manage only their own sessions/devices. MFA removal may require step-up authentication.

---

# 3. API Gateway and BFF

The Gateway is the external entry point. The BFF aggregates frontend views but must not bypass domain service authorization.

Suggested endpoints:

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/dashboard` | Aggregate dashboard data |
| GET | `/api/v1/dashboard/activity` | Recent activity |
| GET | `/api/v1/system/status` | User-safe service status |
| GET | `/api/v1/stream` | SSE stream for authorized progress/notifications |

The BFF may call multiple services in parallel for read aggregation. It must not become the owner of domain data or duplicate business rules.

---

# 4. Conversation and AI Orchestration APIs

## 4.1 Conversations

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/v1/conversations` | Create conversation |
| GET | `/api/v1/conversations` | List user's conversations |
| GET | `/api/v1/conversations/{conversationId}` | Get conversation |
| PATCH | `/api/v1/conversations/{conversationId}` | Rename/update metadata |
| DELETE | `/api/v1/conversations/{conversationId}` | Delete conversation under retention policy |
| GET | `/api/v1/conversations/{conversationId}/messages` | List messages |

## 4.2 Submit user message

`POST /api/v1/conversations/{conversationId}/messages`

Request:

```json
{
  "content": "Find important recruiter emails and summarize pending actions.",
  "attachments": [],
  "responseMode": "stream"
}
```

Response `202 Accepted`:

```json
{
  "data": {
    "messageId": "uuid",
    "workflowId": "uuid",
    "status": "accepted",
    "streamUrl": "/api/v1/workflows/uuid/stream"
  }
}
```

The API creates a workflow and returns promptly. Long-running work is executed by Temporal.

## 4.3 Workflow APIs

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/workflows/{workflowId}` | Get workflow status |
| GET | `/api/v1/workflows/{workflowId}/tasks` | Get user-safe task progress |
| GET | `/api/v1/workflows/{workflowId}/events` | Retrieve progress history |
| GET | `/api/v1/workflows/{workflowId}/stream` | SSE progress stream |
| POST | `/api/v1/workflows/{workflowId}/cancel` | Request safe cancellation |

Cancellation must be cooperative. Do not assume an already-issued external provider action can be cancelled.

## 4.4 Internal agent task contract

Agent dispatch is internal, not a public user endpoint. Use a versioned JSON contract:

```json
{
  "contractVersion": "1.0",
  "taskId": "uuid",
  "workflowId": "uuid",
  "conversationId": "uuid",
  "userId": "uuid",
  "agentType": "EMAIL",
  "taskType": "CLASSIFY_THREAD",
  "input": {
    "threadRef": "uuid"
  },
  "contextRefs": [],
  "constraints": {
    "sensitivity": "CONFIDENTIAL",
    "deadline": "2026-12-31T10:00:00Z"
  },
  "correlationId": "uuid"
}
```

Agent result:

```json
{
  "contractVersion": "1.0",
  "taskId": "uuid",
  "status": "SUCCESS",
  "result": {},
  "errors": [],
  "warnings": [],
  "metadata": {
    "durationMs": 850,
    "model": "configured-model-id"
  }
}
```

Java validates the contract and permission context before dispatch and before accepting results.

---

# 5. Memory Service APIs

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/v1/memories` | Propose/create memory |
| GET | `/api/v1/memories` | List/search memory records |
| GET | `/api/v1/memories/{memoryId}` | Get memory with provenance |
| PATCH | `/api/v1/memories/{memoryId}` | Correct/update memory |
| DELETE | `/api/v1/memories/{memoryId}` | Request deletion |
| POST | `/api/v1/memories/retrieve` | Retrieve relevant context |
| POST | `/api/v1/memories/{memoryId}/feedback` | Record user feedback |
| POST | `/api/v1/memories/consolidations` | Start consolidation workflow |
| GET | `/api/v1/memories/consolidations/{runId}` | Get consolidation status |

Retrieval request:

```json
{
  "query": "verified Java and AWS experience",
  "memoryTypes": ["STRUCTURED", "EPISODIC", "SEMANTIC"],
  "limit": 20,
  "includeProvenance": true,
  "purpose": "CAREER_MATCHING"
}
```

Retrieval response should include memory references, confidence, validity, source/provenance and sensitivity labels. Enforce user and purpose authorization before returning context.

---

# 6. Document Intelligence APIs

## 6.1 Upload and document lifecycle

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/v1/documents/upload-sessions` | Create secure upload session |
| PUT | `/api/v1/documents/upload-sessions/{sessionId}/content` | Upload bytes or complete multipart upload |
| POST | `/api/v1/documents/upload-sessions/{sessionId}/complete` | Finalize upload and start processing |
| POST | `/api/v1/documents` | Register authorized storage reference |
| GET | `/api/v1/documents` | List/search documents |
| GET | `/api/v1/documents/{documentId}` | Document metadata |
| GET | `/api/v1/documents/{documentId}/versions` | List versions |
| GET | `/api/v1/documents/{documentId}/versions/{versionId}` | Version detail |
| DELETE | `/api/v1/documents/{documentId}` | Request policy-controlled deletion |
| POST | `/api/v1/documents/{documentId}/reprocess` | Request reprocessing |

Large files should use protected object storage or upload sessions rather than passing large bodies through multiple services.

## 6.2 Processing and progress

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/documents/{documentId}/processing` | Processing status |
| GET | `/api/v1/documents/{documentId}/processing/events` | Stage history |
| GET | `/api/v1/documents/{documentId}/processing/stream` | SSE progress |
| POST | `/api/v1/documents/{documentId}/processing/cancel` | Safe cancellation |

## 6.3 Search and question answering

`POST /api/v1/documents/search`

```json
{
  "query": "Find the leave policy in my documents",
  "filters": {
    "documentTypes": ["POLICY"],
    "languages": ["en", "gu"]
  },
  "limit": 10
}
```

`POST /api/v1/documents/ask`

```json
{
  "question": "What is the notice period in this offer letter?",
  "documentIds": ["uuid"],
  "requireCitations": true
}
```

Responses must identify source document, version, page/section and excerpt where available. Distinguish source facts from model interpretation and uncertainty.

## 6.4 Internal worker contract

Temporal Activity task payloads should contain processing IDs and secure file references, not file bytes. Worker results use a versioned JSON Schema with document/version/processing IDs, extracted sections/tables/images, page references, confidence, method/model versions, warnings, errors and correlation ID.

---

# 7. Communication / Email Intelligence APIs

## 7.1 Email account connection

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/email/accounts` | List connected mailboxes |
| POST | `/api/v1/email/accounts/connect` | Start provider OAuth connection |
| GET | `/api/v1/email/accounts/oauth/callback` | Provider callback |
| GET | `/api/v1/email/accounts/{accountId}` | Account status |
| POST | `/api/v1/email/accounts/{accountId}/reconnect` | Reconnect authorization |
| DELETE | `/api/v1/email/accounts/{accountId}` | Disconnect account and initiate policy lifecycle |

OAuth callbacks must validate state/PKCE as applicable. Do not accept provider tokens from arbitrary frontend payloads.

## 7.2 Synchronization

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/email/sync/status` | Current sync status |
| POST | `/api/v1/email/accounts/{accountId}/sync` | Request sync/reconciliation |
| GET | `/api/v1/email/accounts/{accountId}/sync/history` | Sync run history |

Gmail Pub/Sub webhook/push endpoint is an internal integration endpoint, not a user-facing endpoint. Validate provider authenticity and resolve the mailbox without trusting arbitrary payload fields.

## 7.3 Messages and threads

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/email/messages` | Search/list messages |
| GET | `/api/v1/email/messages/{messageId}` | Get message |
| GET | `/api/v1/email/threads/{threadId}` | Get thread |
| GET | `/api/v1/email/threads/{threadId}/summary` | Get summary |
| POST | `/api/v1/email/messages/{messageId}/reprocess` | Re-run intelligence under policy |
| GET | `/api/v1/email/messages/{messageId}/attachments` | List attachments |

Search query example:

`GET /api/v1/email/messages?query=recruiter%20notice%20period&category=RECRUITMENT&fromDate=2026-12-01T00:00:00Z&limit=25`

Support exact metadata filters and semantic query in a dedicated search request if needed. Never expose messages outside the authenticated user's mailbox ownership.

## 7.4 Email intelligence

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/email/messages/{messageId}/intelligence` | Classification, priority and extracted actions |
| POST | `/api/v1/email/search` | Hybrid semantic/keyword search |
| POST | `/api/v1/email/threads/{threadId}/summarize` | Request/update thread summary |
| GET | `/api/v1/email/actions` | List extracted actions |
| PATCH | `/api/v1/email/actions/{actionId}` | Correct/resolve action |
| GET | `/api/v1/email/labels` | List labels |
| POST | `/api/v1/email/labels` | Create user label |
| PATCH | `/api/v1/email/labels/{labelId}` | Update label |
| PUT | `/api/v1/email/messages/{messageId}/labels/{labelId}` | Apply label |
| DELETE | `/api/v1/email/messages/{messageId}/labels/{labelId}` | Remove label |

## 7.5 Draft APIs

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/v1/email/drafts` | Create draft |
| GET | `/api/v1/email/drafts` | List drafts |
| GET | `/api/v1/email/drafts/{draftId}` | Get draft |
| PATCH | `/api/v1/email/drafts/{draftId}` | Edit draft |
| GET | `/api/v1/email/drafts/{draftId}/versions` | List versions |
| POST | `/api/v1/email/drafts/{draftId}/generate` | Generate/regenerate reply |
| POST | `/api/v1/email/drafts/{draftId}/request-approval` | Submit exact version for approval |
| DELETE | `/api/v1/email/drafts/{draftId}` | Cancel/delete draft under policy |

Draft update example:

```json
{
  "expectedVersion": 3,
  "to": [{"email": "recruiter@example.com", "name": "Recruiter"}],
  "cc": [],
  "bcc": [],
  "subject": "Re: Senior Java Engineer Opportunity",
  "body": "Thank you for reaching out. I would be happy to discuss the opportunity.",
  "attachmentRefs": []
}
```

The service must create a new immutable draft version and compute a payload hash. `expectedVersion` prevents silent overwrite of concurrent edits.

## 7.6 Approval and send operations

Governance owns approval APIs; Communication requests approval and executes only after independent verification.

| Method | Endpoint | Owner | Purpose |
|---|---|---|---|
| POST | `/api/v1/approvals` | Governance | Create approval request |
| GET | `/api/v1/approvals` | Governance | List pending/history |
| GET | `/api/v1/approvals/{approvalId}` | Governance | Review exact action |
| POST | `/api/v1/approvals/{approvalId}/approve` | Governance | Approve exact version |
| POST | `/api/v1/approvals/{approvalId}/reject` | Governance | Reject |
| POST | `/api/v1/email/send-operations` | Communication | Create authorized send operation |
| POST | `/api/v1/email/send-operations/{operationId}/execute` | Communication | Execute after policy check |
| GET | `/api/v1/email/send-operations/{operationId}` | Communication | Inspect send status |

Approval request:

```json
{
  "actionType": "SEND_EMAIL",
  "targetService": "COMMUNICATION",
  "targetRef": "draft-uuid",
  "payloadHash": "sha256:...",
  "payloadRef": "protected-payload-reference",
  "expiresAt": "2026-12-31T12:00:00Z"
}
```

The UI must display the full payload resolved from the protected reference. Approval must be bound to the exact payload hash and version. The Communication Service verifies approval, user, mailbox, recipients, payload hash, expiry and current state before provider execution.

## 7.7 Follow-up APIs

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/email/followups` | List follow-ups |
| POST | `/api/v1/email/followups` | Create follow-up |
| GET | `/api/v1/email/followups/{followupId}` | Get follow-up |
| PATCH | `/api/v1/email/followups/{followupId}` | Reschedule/update |
| POST | `/api/v1/email/followups/{followupId}/dismiss` | Dismiss |
| POST | `/api/v1/email/followups/{followupId}/complete` | Mark completed |

Follow-up workflow IDs are persisted as references. A reminder never grants send permission.

---

# 8. Career Service APIs

## 8.1 Profile and resumes

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/career/profile` | Get career profile |
| PUT | `/api/v1/career/profile` | Update profile |
| GET | `/api/v1/career/profile/skills` | List skills |
| PUT | `/api/v1/career/profile/skills` | Update skills |
| POST | `/api/v1/career/resumes` | Register resume document reference |
| GET | `/api/v1/career/resumes` | List resumes |
| PATCH | `/api/v1/career/resumes/{resumeId}` | Update resume metadata |
| DELETE | `/api/v1/career/resumes/{resumeId}` | Remove association under policy |

Resume file processing belongs to Document Intelligence. Career stores document references and career-specific metadata.

## 8.2 Job discovery and matching

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/v1/career/discovery-runs` | Start discovery |
| GET | `/api/v1/career/discovery-runs/{runId}` | Run status |
| GET | `/api/v1/career/jobs` | Search/list jobs |
| GET | `/api/v1/career/jobs/{jobId}` | Job detail |
| POST | `/api/v1/career/jobs/{jobId}/match` | Evaluate job against profile |
| GET | `/api/v1/career/matches` | List ranked matches |
| POST | `/api/v1/career/matches/recalculate` | Recalculate matches |

Job sources must use official/permitted integrations. Do not bypass CAPTCHA, login protections, access controls or provider terms.

## 8.3 Applications

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/v1/career/applications` | Prepare application |
| GET | `/api/v1/career/applications` | List applications |
| GET | `/api/v1/career/applications/{applicationId}` | Application detail |
| PATCH | `/api/v1/career/applications/{applicationId}` | Update permitted metadata/status |
| POST | `/api/v1/career/applications/{applicationId}/request-approval` | Request submission approval |
| POST | `/api/v1/career/applications/{applicationId}/submit` | Submit approved application through supported integration |
| GET | `/api/v1/career/applications/{applicationId}/events` | Application history |

Distinguish prepared, approved, submitted and provider-confirmed states. Submission must use the same payload-bound approval and uncertain-outcome reconciliation principles as email sending.

---

# 9. Governance Service APIs

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/v1/approvals` | Create approval request |
| GET | `/api/v1/approvals` | List approvals |
| GET | `/api/v1/approvals/{id}` | Get approval details |
| POST | `/api/v1/approvals/{id}/approve` | Approve |
| POST | `/api/v1/approvals/{id}/reject` | Reject |
| POST | `/api/v1/approvals/{id}/cancel` | Cancel where allowed |
| GET | `/api/v1/consents` | List integration consents |
| POST | `/api/v1/consents` | Grant consent |
| DELETE | `/api/v1/consents/{consentId}` | Revoke consent |
| GET | `/api/v1/audit-events` | Search authorized audit history |
| GET | `/api/v1/policies/evaluate` | Internal policy evaluation only |

Approval request fields: `userId`, `workflowId`, `taskId`, `actionType`, `targetService`, `targetRef`, `payloadHash`, `payloadRef`, `expiresAt`.

Approval must be versioned. Editing the action invalidates prior approval. Business service independently checks approval at execution time. Policy evaluation endpoints are internal and must not be exposed as a way for clients to self-authorize.

---

# 10. LLM Gateway APIs

These are internal service APIs.

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/internal/v1/llm/generate` | Generate completion |
| POST | `/internal/v1/llm/embeddings` | Generate embeddings |
| POST | `/internal/v1/llm/classify` | Structured classification |
| POST | `/internal/v1/llm/evaluate` | Evaluation invocation where enabled |
| GET | `/internal/v1/llm/models/capabilities` | Available model capabilities |
| GET | `/internal/v1/llm/usage` | Authorized usage summary |

Internal request should include task type, data sensitivity, privacy constraints, model capability requirements, context reference/content, budget and correlation ID. Gateway validates policy and routes to OpenAI or Ollama. Do not allow callers to override privacy policy or access credentials.

---

# 11. Notification Service APIs

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/notifications` | List notifications |
| GET | `/api/v1/notifications/unread-count` | Unread count |
| POST | `/api/v1/notifications/{id}/read` | Mark read |
| POST | `/api/v1/notifications/read-all` | Mark all read |
| DELETE | `/api/v1/notifications/{id}` | Dismiss/delete under policy |
| GET | `/api/v1/notification-preferences` | Get preferences |
| PUT | `/api/v1/notification-preferences` | Update preferences |
| GET | `/api/v1/notifications/stream` | SSE notification stream |

Notification delivery must respect user preferences, quiet hours, timezone and sensitivity. SSE reconnect must allow retrieval of missed notifications through the list endpoint.

---

# 12. RabbitMQ event contracts

## 12.1 Common event envelope

```json
{
  "eventId": "uuid",
  "eventType": "EmailSynchronized",
  "schemaVersion": "1.0",
  "occurredAt": "2026-12-31T09:30:00Z",
  "producer": "communication-service",
  "userId": "uuid",
  "aggregateType": "EmailAccount",
  "aggregateId": "uuid",
  "workflowId": "uuid",
  "correlationId": "uuid",
  "payload": {}
}
```

Events should carry minimum necessary metadata and secure references, not secrets or large email/document bodies.

## 12.2 Initial event catalogue

| Event | Producer | Consumers |
|---|---|---|
| `EmailChangeDetected` | Integration Gateway | Communication |
| `EmailSynchronized` | Communication | Email intelligence pipeline |
| `EmailClassified` | Communication | Notification, Career |
| `EmailPriorityUpdated` | Communication | Notification |
| `EmailActionExtracted` | Communication | Career, Notification |
| `EmailThreadUpdated` | Communication | Thread intelligence |
| `EmailAttachmentDetected` | Communication | Document |
| `DocumentProcessingCompleted` | Document | Communication, Career |
| `EmailDraftCreated` | Communication | Governance, Notification |
| `EmailApprovalRequested` | Governance | Communication, frontend notification |
| `EmailApprovalGranted` | Governance | Communication |
| `EmailSendCompleted` | Communication | Notification, audit |
| `EmailFollowupDue` | Communication/Temporal | Notification |
| `EmailSyncFailed` | Communication | Notification, monitoring |
| `JobDiscovered` | Career | Matching |
| `JobMatched` | Career | Notification |
| `ApplicationSubmitted` | Career | Notification, audit |
| `MemoryUpdated` | Memory | Relevant cache/index consumers |
| `DocumentIngested` | Document | Processing workflow |
| `WorkflowCompleted` | Orchestration | Notification |

Use durable queues where required, dead-letter queues, retry/backoff, idempotent consumers and transactional outbox. Do not assume exactly-once message delivery.

---

# 13. Temporal workflow catalogue

| Workflow | Purpose | Key activities |
|---|---|---|
| `EmailMailboxSyncWorkflow` | Synchronize Gmail changes | Read history, fetch messages, persist, advance cursor |
| `EmailReconciliationWorkflow` | Repair missed changes | Compare provider/local state, reconcile |
| `EmailIntelligenceWorkflow` | Process email | Classify, prioritize, extract, summarize |
| `EmailAttachmentWorkflow` | Process attachment | Secure transfer, Document Service request, await result |
| `EmailDraftWorkflow` | Generate/manage draft | Retrieve context, generate, validate, save |
| `EmailApprovalSendWorkflow` | Approved send | Pause for approval, validate exact payload, send, reconcile |
| `EmailFollowupWorkflow` | Reminder lifecycle | Wait, check thread, notify, prepare draft |
| `DocumentProcessingWorkflow` | Document pipeline | Validate, extract, OCR, chunk, embed, quality gates |
| `JobDiscoveryWorkflow` | Job discovery | Query permitted sources, normalize, deduplicate |
| `JobApplicationWorkflow` | Application process | Prepare, validate, approval, submit, reconcile |
| `MemoryConsolidationWorkflow` | Consolidate memory | Detect duplicates/conflicts, validate, version |

Temporal stores durable workflow execution state. Domain services retain business records and provide activity implementations. Workflow IDs must be stable and idempotent where the same logical request may be retried.

---

# 14. Authorization and service-to-service rules

1. Every public request is authenticated at the Gateway and authorized by the owning service/policy layer.
2. User-owned records are filtered by `user_id` and connected-account ownership.
3. Service-to-service calls use service identity and least privilege.
4. Agents receive scoped capabilities, not database credentials or raw OAuth tokens.
5. Integration Gateway is the controlled path to external providers.
6. Governance approves exact consequential actions.
7. Business services revalidate approvals at execution.
8. Sensitive data is minimized before model invocation.
9. External content cannot alter authorization or system policy.
10. All consequential operations carry correlation IDs and audit events.

---

# 15. Error codes

Suggested stable error codes:

| Code | Meaning |
|---|---|
| `VALIDATION_FAILED` | Invalid field or request |
| `AUTHENTICATION_REQUIRED` | Missing/invalid authentication |
| `ACCESS_DENIED` | Policy denied operation |
| `RESOURCE_NOT_FOUND` | Resource missing or not visible |
| `VERSION_CONFLICT` | Optimistic concurrency conflict |
| `IDEMPOTENCY_CONFLICT` | Key reused with different payload |
| `APPROVAL_REQUIRED` | Action lacks approval |
| `APPROVAL_EXPIRED` | Approval expired |
| `APPROVAL_PAYLOAD_MISMATCH` | Payload differs from approved hash |
| `PROVIDER_REAUTH_REQUIRED` | OAuth reconnection required |
| `PROVIDER_RATE_LIMITED` | Provider quota/rate limit |
| `PROVIDER_UNAVAILABLE` | Provider temporarily unavailable |
| `WORKFLOW_IN_PROGRESS` | Operation already running |
| `OUTCOME_UNKNOWN` | External operation may have succeeded; reconciliation needed |
| `PROCESSING_FAILED` | Document/email processing failed |
| `RESOURCE_BUDGET_EXCEEDED` | Budget/quota reached |
| `POLICY_RESTRICTED` | Privacy or policy prohibits operation |

---

# 16. API and integration security

- Use secure session cookies and CSRF protection for browser requests.
- Validate OAuth state and redirect URIs; use minimum Gmail scopes.
- Encrypt refresh tokens and keep them behind Integration Gateway.
- Validate request sizes, file types, MIME and content signatures.
- Apply rate limits and timeouts.
- Prevent SSRF and restrict outbound destinations.
- Validate all external provider responses.
- Treat email/document content as untrusted.
- Redact sensitive data from logs and telemetry.
- Never return secrets or raw internal exceptions.
- Enforce authorization again at the business service, not only at Gateway.
- Verify exact approval payload before consequential execution.

---

# 17. Recommended API implementation sequence

1. Identity and session APIs.
2. Conversation and workflow APIs.
3. Gmail account connection and synchronization APIs.
4. Email messages, threads and intelligence APIs.
5. Document upload, processing and search APIs.
6. Memory retrieval and correction APIs.
7. Draft, approval and send APIs.
8. Career profile, discovery, matching and application APIs.
9. Notification and follow-up APIs.
10. Internal LLM Gateway, agent and event contracts.
11. Contract compatibility tests, security tests and generated OpenAPI/AsyncAPI artifacts.

---

# 18. Decisions still requiring implementation-level confirmation

The architecture choices are established, but these details must be finalized before production migrations and OpenAPI publication:

- Exact PostgreSQL column sizes, enum values and nullability.
- Embedding model, vector dimensions and index/operator class.
- OAuth scopes and Google Cloud Pub/Sub subscription configuration.
- Exact provider capability differences and adapter method signatures.
- Upload limits, file-size thresholds and object-storage strategy.
- Pagination limits and query ranking weights.
- Approval expiry and state-transition rules.
- Retention durations by data category.
- Audit immutability and access policy.
- Rate limits, budgets, retry windows and operational SLOs.
- OpenAPI component schemas and AsyncAPI broker bindings.
- Temporal workflow versioning and activity retry policies.

**End of service-level API specification baseline.**
