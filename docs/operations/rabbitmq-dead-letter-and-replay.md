# RabbitMQ dead-letter inspection and replay

The reusable M5 topology declares durable exchange `assistant.events.dlx.v1` and parking queue `assistant.events.dead-letter.q` (local management UI: `http://localhost:15672`, loopback only). No application consumer or business queue currently exists, so normal application traffic cannot yet reach this queue. Do not create sample business events to simulate production recovery.

## Inspect safely

1. Confirm a known consumer retry/DLX incident and record the event ID, type, schema version, producer, failure time and queue without copying the payload into tickets or logs.
2. Inspect queue depth and broker health in the management UI. Do not use `Get messages` with requeue disabled: that removes messages.
3. If payload inspection is needed, restrict it to an authorized operator, redact personal content, and avoid screenshots or clipboard retention. Preserve the original message and headers in an approved encrypted incident record only when policy permits.
4. Check the consumer error reason and current schema/handler version. Treat repeated validation or deterministic handler errors as poison messages.

## Replay controls

There is no automatic replay tool in M5. Replay requires an operator and the future owning service team to verify the fix, target queue/binding, schema compatibility, and durable idempotency store behavior. Replay must preserve the original `eventId` so deduplication can prevent repeated effects. Never republish to the DLX or a route that dead-letters straight back to the same queue. Use a small bounded batch, observe acknowledgements and resulting effects, and stop at the first repeated failure. Record the operator, reason, IDs, target, counts, and outcome without recording private payloads.

Until a real consumer and controlled replay procedure are implemented and tested, do not replay by hand through the management console. Exporting a message and republishing it can lose headers or alter delivery semantics and is not an approved recovery path. Operator approval is required for any production replay; production replay authorization and audit requirements remain open decisions.

**Test status:** Testcontainers verifies durable declarations, confirms/returns, bounded retry and parking/DLX behavior with fixtures. It does not prove application-level replay or successful business-effect recovery because no business consumer exists.
