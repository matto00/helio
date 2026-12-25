## Standing Constraints

- [C1] V170 is the only migration, additive, no data DML; both tables ENABLE + FORCE RLS; proven through the real chain as a non-superuser; number re-checked on origin/main before merge.
- [C2] The ingest token never appears in a path, query, log line, audit row, error or any response but its creation; only its SHA-256 is stored.
- [C3] Every refusal before the token is accepted (other than the address `429` and a failed lookup's `503`) is one byte-identical 401, decided before the body is read; the caller-supplied source id is never a query key on the bypass pool.
- [C4] Writes run in the source owner's RLS context on the app pool, tested with a role that does not bypass RLS.
- [C5] Flag `webhookSource` off for every tier; append, dedupe and replay are not built.
- [C6] Red first with raw output committed as .txt; each guard has a mutation shown red; no file created or grown past ~400 lines.
- [C7] `helio-mcp` is not changed. (Its other half, "no agent merge", was retired on 2026-12-25: the driver reports that the owner chose "Auditor may merge" in the driver's form that day, given green CI, the final review and the driver's own check.)

## 1. Red first

- [x] 1.1 Write the failing specs of 4.1 to 4.4 against stubs and commit the raw red run as `red-run/*.txt` before implementation code

### Backend

## 2. Backend

- [x] 2.1 V170 (D1 to D3) and update `docs/user-reference-inventory.md`, `docs/secrets-inventory.md`, `docs/dev-data-teardown.md`; verify the migration specs pass
- [x] 2.2 Config, `WebhookSource`, kind, `push` transport, registry entry, brand, codec and every `S3Source` arm that applies (D9); verify registry, brand and drift-check specs
- [x] 2.3 `FeatureFlags.WebhookSource`, `AuthRefusal`, flag fixtures and `docs/feature-flags.md`; verify the flag consistency specs
- [x] 2.4 `DataSourceWebhookOps` (replace, read, counts, token upsert/status/revoke/find by hash) with the D7 lock order; verify the repository spec
- [x] 2.5 `WebhookPayloadReader`: bytes to rows and schema with every D6 guard, pure apart from the reservations; any non-fatal parse failure is the `400` and is never logged with its message (spray throws `NumberFormatException` for `1e99999999999`); shared limit and selector texts and the selector's "REST source" WARN are re-worded for this kind; verify its unit spec
- [x] 2.6 `WebhookIngestService` (admit, rate limit, read, write, auto-run) and `WebhookIngestTokenService` (create, status, revoke, audit); verify the service specs
- [x] 2.7 `WebhookIngestRoutes` mounted per D4, `authorization` in `ignore-illegal-header-for`, its address policy and both env vars (documented in the helio-env-vars skill); verify the route spec
- [x] 2.8 Owner token routes and `SourceWebhookOps` create, preview (`SourceService` has no engine today: wire one with an injectable rows pool) and the four refusals; verify the route specs
- [x] 2.9 Engine load arm, claim, cost estimator and row counts (D8); verify a run reads stored rows
- [x] 2.10 Password reset revokes tokens, counts them in the audit row and names them in the notice; verify the reset specs
- [x] 2.11 Schemas, helio-api-contract skill, connectors README; verify `check-schema-drift` passes
- [x] 2.12 D7a: V170's `armed_by_delivery` and `run_armed`, `armForDelivery`, the one `upsertDebounce` change, `not_before` and the spaced re-arm of flagged rows in `rearmAfterGuardRejection`, the path through `AutoRunTriggerService` (reporting an evaluation error), the tick's re-arm pass, env var documented; red first; verify 4.6

### Frontend

## 3. Frontend

- [x] 3.1 Types, labels, service calls, brand and flag entries, fixtures; verify typecheck and the brand fixture tests
- [x] 3.2 `WebhookSourceForm` through `BRAND_FORMS`; verify its Jest spec
- [x] 3.3 `WebhookDeliverySection` (URL, token controls, one-time display, last delivery, example, "no active token" state with the password-reset reason) per DESIGN.md; verify its Jest spec
- [x] 3.4 Hide refresh, test and settings-edit affordances for the kind; verify the detail panel spec

### Tests

## 4. Tests

- [x] 4.1 Auth: every refusal case byte-identical, no body read, one lookup, token refused on other routes, cookie ignored; failed token lookup and failed tier lookup both `503`; mutations: drop the path-id check, drop the kind join, drop the flag check, `isOn` for `decide`, read the token from the query
- [x] 4.2 Bounds: every status in the spec, stalled sender frees capacity, declared and streamed oversize, gzip, `application/cloudevents+json` accepted, `1e400` (`200`) and `1e99999999999` (`400`), 9 same-hash names, U+0000 and unpaired surrogate each in a top-level name, nested name and value (`422`), "too dense" with an injected budget (2 MiB cannot reach the real one), preview refused `503` on a full pool
- [x] 4.3 Atomicity: two deliveries at once, delivery during a run, rotate and revoke mid-body, failure after delete rolls back; mutation: drop `lockSource` or the token re-check
- [x] 4.4 RLS as a non-bypass role: owner writes, other user cannot read or change either table, reset and teardown leave nothing; the hash lookup, engine read and reset run as `helio_privileged`
- [x] 4.5 Redaction: token absent from every response, audit row and log line at every level (Slick's loggers included), hash absent from responses, audit rows and logs at INFO and above; on a REAL bound server, `Bearer <token>` and `Bearer "token"` sent raw leave no token in the log (mutation: remove the `application.conf` entry)
- [x] 4.6 Auto-run: red first, deliveries every 2 s over a controlled clock never become due through `upsertDebounce`; then the D7a table row by row, 5 minutes of 2 s deliveries (spacing, max wait, last delivery read), ten pipelines of one owner (4 per 60 s, 330 s, two instances arming at once), manual runs cancelling during a stream, a second pipeline due near `claimed_at + 60 s`, guard rejection during a stream, the round 5 simulation's cases as a real test, red first (12, 20 and 30 pipelines; a 3 minute guard block; an instance down; rows overdue together; cap refusals that already took a rate slot: at most one full `pipeline_run_rate_window`, then at most 4 per window), guard rejection then a dataset write (Retry-After kept), a lost arm healed by the tick and not retried past 10 min, a pipeline reading both a dataset and a webhook source (dataset run due in 5 s and woken on time), existing dataset specs unedited, nothing on refusal, no denial in the answer; schema drift after a changed payload
- [x] 4.7 100 maximum deliveries: record table size and heap in `measurements.md`
- [x] 4.8 e2e `hel604-webhook-source`: flag off hides the tile; on: create, token, deliver by plain HTTP without a session, preview, rotate; both themes at 1280 and 390
