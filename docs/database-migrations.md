# Database migration and recovery guide

Flyway owns the schema. Published migrations are append-only; never edit an applied V1-V8 file. The application role must not own DDL. Run migrations with a separate controlled role, then run the service with least-privilege DML grants.

## Current sequence

| Version | Boundary |
| --- | --- |
| V1 | Initial approval, lease, and audit schema. |
| V2 | Approval state-machine constraints and atomic decision support. |
| V3 | Persistent execution jobs, idempotency, locks, and recovery fields. |
| V4 | Tenant columns, constraints, and tenant-bound indexes. |
| V5 | Signed append-only audit event envelopes and key IDs. |
| V6 | Serialized audit append head updates. |
| V7 | Durable latest-chain-head audit anchor outbox, claim/retry state, and indexes. |
| V8 | Durable tenant-scoped MCP invocation idempotency, approval/execution linkage, and lookup indexes. |
| V9 | Removes the legacy partition columns, preserves workflow data, and restores installation-wide primary keys and idempotency constraints. |

## Deployment procedure

1. Take and verify a PostgreSQL backup/PITR restore point. Record the current Flyway version and application artifact digest.
2. Stop incompatible old writers when a migration changes their assumptions. V7 is additive, but a mixed deployment will leave old-writer events unqueued for external anchors. V8 is also additive, but old application versions do not persist MCP invocation idempotency. Roll writers together; during rollback, disable high-risk and MCP state-changing calls or perform a reviewed backfill before declaring anchor or invocation completeness.
3. Run `mvn -B verify` and a clean-database migration in CI. Against staging, run `flyway validate` with the exact production artifact and migration role.
4. Apply migrations once. Confirm `flyway_schema_history` success and inspect constraint/index creation without changing checks to make deployment pass.
5. Start API/workers. Verify readiness, database pool, execution queue, audit append, `safeops.audit.anchor.pending`, and publisher acknowledgements.
6. Run an RBAC smoke test, one globally idempotent execution, one audit integrity check, and one external anchor lookup by stable `anchorId`.

## Failure and rollback

Do not delete a successful Flyway history row or edit a checksum. If migration fails before commit, fix forward with a reviewed new migration or restore the pre-deployment database according to the change window. Application rollback is safe only when the older binary understands the upgraded schema. V7/V8 are additive, but older writers do not populate the anchor outbox or durable MCP invocation records, so high-risk writes and MCP state-changing calls must remain disabled during an older-binary rollback.

For disaster recovery, restore PostgreSQL, run Flyway validation, verify a sample of installation-wide HMAC chains, compare restored chain heads with immutable external anchors, and republish pending outbox rows. Duplicate publication is expected and must be idempotent. Never mark an anchor published solely to reduce backlog.
