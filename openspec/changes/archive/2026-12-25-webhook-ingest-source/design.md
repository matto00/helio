## Context

See `proposal.md` for why, `specs/` for the required behaviour. Facts checked on `1d03d8b9f`:

- `HookRoutes`/`HookTriggerService` (`POST /api/hooks/run`) start a pipeline run under a PAT that resolves to the full
  user and is confined by `AuthDirectives.confineScopedToken`. They take no data.
- Two stores hold rows today: `dataset_rows` (V106; one JSONB array per row, positional against `dataset_schema`,
  `DatasetMaxRows = 500`, statement triggers from V132) and stored files (csv/text/pdf/image).
- `RateLimitDirective` hands a request without a resolving credential to the shared `anonymous` address budget.
- HEL-2239 (unmerged) removes `inferred_schema` from whole-row reads. New code here must not read it off a source row.

## Goals / Non-Goals

**Goals:** a small public surface that grants one capability; atomic replace; a store HEL-606/609/610 extend with no
migration of rows. **Non-Goals:** a job queue, streaming parse, cross-instance rate limits (`RateLimiter` is per
instance by design, HEL-495; production runs at most two).

## Decisions

**D1. Rows are stored one delivery per row, in a new table.** V170 creates

```sql
webhook_payloads(id uuid PK, data_source_id text NOT NULL REFERENCES data_sources ON DELETE CASCADE, seq bigint NOT NULL,
  received_at timestamptz NOT NULL, row_count int NOT NULL, byte_count int NOT NULL, rows text NOT NULL,
  UNIQUE (data_source_id, seq))
```

`rows` is the compact JSON array of the selected row objects, before flattening (flattened at read, as REST is). It is
`text`, not `jsonb`: nothing queries inside it, so jsonb would only add parsing on each write and read. Replace deletes the source's rows and inserts one with the next `seq`.
A reader selects `rows ... ORDER BY seq` in ONE statement and concatenates, so it already serves several deliveries.

| Need | `webhook_payloads` (chosen) | `dataset_rows` | stored file |
| --- | --- | --- | --- |
| Write of 10,000 rows | 1 insert | 10,000 inserts, 2 more indexes and the V132 triggers on each delete | 1 object |
| Nested or changing columns | kept as sent | positional: every row rewritten when columns change | kept |
| Rows and schema change together | one transaction | one transaction | no: object and database cannot commit together, and an in-place overwrite loses the last good copy |
| HEL-606 append + total cap | insert `seq+1`; cap from `sum(row_count)`, `sum(byte_count)`; trim = delete the oldest | insert per row | rewrite the whole object per post (GCS has no append here) |
| HEL-609 dedupe | in the app under the source lock, by compacting | easier (SQL per row) | rewrite |
| HEL-610 replay | deliveries kept whole with `received_at` | delivery boundaries lost | one object per delivery plus an index table |
| Delete, teardown, RLS | cascade; owner policy | exists | deletion queue; RLS does not cover objects |

`dataset_rows` also has a 500-row cap and a kind the user edits by hand, so raising it changes that feature. Cost of the choice:
dedupe cannot be a SQL unique index. HEL-606 needs no DDL for rows, only somewhere for its watermark and a mode.

**D2. The token is its own credential, not an extended PAT.** A PAT resolves to its user and is then narrowed; a narrowing bug is
full account access. `webhook_ingest_tokens(data_source_id text PK REFERENCES data_sources ON DELETE CASCADE, token_hash
text NOT NULL UNIQUE, created_at, last_used_at)` names a source and no user. Prefix `helio_whk_`, 32 bytes from
`SecureRandom`, hashed with `TokenHashing`; `AuthDirectives` only resolves `helio_pat_`, so the token is anonymous on every
other route. The table keeps the hash out of `data_sources.config`, which many serializers copy.

**D3. RLS.** Both tables ENABLE and FORCE RLS with a USING and WITH CHECK policy through the owning `data_sources` row (the `dataset_rows_owner`
shape), and explicit grants to `helio_privileged` (as V161), which the hash lookup, the engine read and the reset use. The migration has no data DML. It also widens `data_sources_source_type_check` with `webhook` (V169's list kept).

**D4. Mount.** `WebhookIngestRoutes` sits in `ApiRoutesTree` inside `cors`, the top-level handlers and trace context, but
BEFORE `pathPrefix("api")`, like `health.routes`: no cookie, CSRF, PAT confinement, general limiter or `anonymous`
budget applies. It calls `clientIpLimiter.observe` and `limit(webhookIngest)`, a new `IpRateLimitConfig` policy
(`WEBHOOK_INGEST_IP_LIMIT`, 600 per 60 s). Only POST on the exact path matches. Pekko logs a header it cannot parse WITH its value, before any route
runs, so `Bearer <token>` or `Bearer "token"` (a likely user mistake) would log a live token: `authorization` joins `x-forwarded-for` in
`ignore-illegal-header-for` (`application.conf`). Only a real bound server shows this; the route test kit never parses raw headers.
`ApiRoutesTree.scala` is at 388 lines: the wiring adds a few lines there and the rest lives in its own file.

**D5. Admission.** (1) address limit; (2) `sha256(token)`, or of a fixed dummy when absent or not `helio_whk_`; (3) one
privileged-pool query BY HASH joining `data_sources` on kind `webhook`, returning source id, owner id, stored hash and `config`
(bypass is right as in `ApiTokenRepository.findUserByTokenHash`: this is the authentication step; the caller's id is never a query key); (4)
`MessageDigest.isEqual` on the hash and on the path id; (5) `FeatureGate.decide(webhookSource, owner)`. Any miss, and `Some(false)`, is one shared
`401 {"message":"Unauthorized"}`. A FAILED lookup in step 3, or `None` in step 5 (the tier could not be read), is the existing `503` (HEL-1577) with
`Retry-After`, never `401`: many senders treat `401` as permanent. `isOn` is wrong here because it turns a failed read into "off". Step 5 runs only for a holder of a valid token, who already knows the
source exists. Everything after runs as the owner, `AuthenticatedUser(owner, source = AuditSource.System)`.

**D6. Reading the body.** Order and statuses: spec "Deliveries are bounded". The per-source limiter is an
`InMemoryRateLimiter` keyed by source id (`WEBHOOK_INGEST_RATE_LIMIT_PER_MINUTE`, 30). The body, then its parse, are held
under `ReadReservations`/`PageHold` from the shared default-read pools: principal `webhook:<ownerId>`, so pushes never take
the owner's REST slots; the slot, body and parse waits share ONE 3 s deadline. `toStrict(10 s, 2 MiB)`; `JsonValueScan.scanWide` then
`estimateParseBytes`, plus 64 bytes a number and 2 a character of it for the string `BigDecimal` caches when printed (`WebhookNumberHold`), before the text is decoded; strict UTF-8 decode; `JsonParser` with max depth 64;
`RestRootSelector.bounded`; objects only; row count; then one walk of the selected rows refuses U+0000, U+FFFF (spray reads it as end of input, so the stored text could not be parsed again) or an unpaired surrogate in ANY name or
value. Names go into `inferred_schema` (jsonb, which refuses U+0000: a `500` otherwise), values reach jsonb in a run's snapshots, and encoding turns an unpaired
surrogate into `?`, which can merge two names. One rule for names and values keeps "stored" meaning "can be run". Then `JsonFlattener.detectColumns` (same-hash and long-name guards) and its column count at most
1,000; then `SchemaInferenceEngine` and `SchemaInferenceFacade.toSchemaFields`. Selector errors are re-worded to a fixed text. Every outcome
releases what it holds. The whole request stays under Pekko's 20 s timeout. The text to be stored can differ in form from what was sent (a long number
grows), so before the write it is parsed back with the one setting every reader of `webhook_payloads.rows` uses (`StoredParserSettings`) and compared with the
rows: that check is what makes a `200` mean the delivery can be read.

**D7. The write** is one `withUserContext(owner)` transaction in a new `DataSourceWebhookOps` mixin of `DataSourceRepository`: `lockSource`; re-check that
the token row still holds the admitted hash (else roll back, `401`) and stamp `last_used_at`; delete and insert payloads;
update `inferred_schema` (not for an empty array) and `updated_at`. Lock order everywhere: `users`, then source, then token. Token creation follows
`createIfSessionAlive`: `users FOR SHARE`, session still alive, `lockSource`, upsert. Password reset holds `users FOR UPDATE` and deletes the
account's token rows in its transaction. The post is not audited (30 per minute would flood the log): the payload row and `last_used_at` are the record; one INFO line has source id,
row count and byte count. After commit, the auto-run is armed (D7a) as the owner, not awaited: the sender gets
nothing from the wait, and a slow evaluation must not turn a stored delivery into a timeout that the sender repeats (harmless here, duplicate rows under HEL-606).

**D7a. Arming the auto-run (driver ruling 2026-12-24).** A dataset write pushes a pending run forward (`fire_at = GREATEST(current, new)`,
`PipelineAutoRunDebounceRepository.upsertDebounce`): 30 deliveries a minute against a 5 s window would push it for ever. A delivery therefore arms through its own
privileged transaction, `armForDelivery`: (1) `pg_advisory_xact_lock` keyed by the PIPELINE's owner, in its OWN statement (in one statement with the read, the snapshot is older than the lock and concurrent sessions pick the same time); (2) `earliest` = the smallest time that is at least `now + 5 s`
(`now` taken here), at least 60 s after the pipeline's last auto-run started (`pipeline_runs`, `trigger_source = 'auto-run'`, `started_at > now - 60 s`, V136's index), and at least 15 s away
from every delivery-armed due time and every auto-run start of the last 15 s on the owner's OTHER pipelines; (3) upsert the debounce row as below. Occupied times are read from live rows, not
from a counter, so a cancelled or replaced run frees its time. The pipeline's own debounce row is read `FOR UPDATE` after the advisory lock, so a claim cannot slip between the read and the upsert. Lock order: advisory lock, then debounce row; the re-arm of a flagged row takes the same two in the same order, every other writer only the debounce row. On conflict:

| Row state | `fire_at` becomes |
| --- | --- |
| no row | `earliest` |
| pending (`claimed_at` null), however armed | unchanged: a delivery never moves a pending run, later or earlier |
| claimed, and the pipeline has an active `auto-run` run | `earliest` (that run is the claim's, or the claim only waits for it) |
| claimed otherwise | `earliest` searched with `claimed_at + 60 s` as one more lower bound, so the 15 s rule still holds (the claimed run may be about to start and has no `pipeline_runs` row) |

V170 adds `armed_by_delivery boolean NOT NULL DEFAULT false` to the debounce row, true when a delivery set the due time. `upsertDebounce` changes in one way only: it clears
the flag, and where it was set takes `GREATEST(not_before, now + 5 s)` instead of `GREATEST(fire_at, now + 5 s)`. `not_before timestamptz NULL` (V170) is the Retry-After of a guard rejection: for a flagged row
`rearmAfterGuardRejection` takes the owner's advisory lock, searches as in (2) from the Retry-After, keeps the flag and stores the Retry-After in `not_before`, so refused runs keep their 15 s spacing instead of
all firing at the next window; a row without the flag is re-armed exactly as today. A dataset write or a delivery that sets a new time clears `not_before`. So a dataset write is due 5 s later exactly as today even on a pipeline that also reads a webhook source, and its wake
matches the row. Every case also sets `claimed_at = NULL`, `guard_retry_count = 0`, the writer and a new `write_generation`, as a dataset write does. So a delivery after the claim
survives `releaseClaim`'s compare-and-delete, and one after a run's admission snapshot survives `cancelIfGeneration`: the last delivery is read by a run that
starts after it (exceptions below). The wake listener gets the row's real `fire_at` (`RETURNING`), and only when it is in the
future: an overdue row belongs to the tick or to the wake already queued.

Numbers: 60 s per pipeline (`WEBHOOK_AUTO_RUN_MIN_SPACING_SECONDS`) and 15 s between any two delivery-armed due times of one owner, so deliveries schedule at most 1 of the
owner's 10 runs per 60 s for one pipeline and at most 4 for any number, leaving 6. An idle source's first delivery is due after 5 s (its fan-out to n pipelines at 5, 20, 35, ... s). With N webhook-fed
pipelines, each has at most one pending run and each occupied time rules out less than 30 s, so a committed delivery's run is due at most `60 + 30 x (N - 1)` s later at any delivery rate (60 s for one,
330 s for ten; 15 s per pipeline is typical), plus the rest of an active run and any guard wait. Runs that fell overdue (instance down, long active run) may start together and
can fill one whole rate window; the guard refuses the rest, whose re-arm spaces them again (with slow senders, 20 to 90 s apart, the next two windows can still use 6 or 7). The guard's separate cap of 3 concurrent runs is not reserved: 4 starts a minute that each run over 45 s can hold it, as dataset writes can today.

Durable: the arm runs after the commit and is not awaited, so an instance stop there would lose a sender's LAST delivery. `webhook_payloads.run_armed boolean NOT NULL DEFAULT false` is
written with the delivery and set true, BY PAYLOAD ID, once every pipeline of the source was evaluated without an error. A source's pipelines are armed one after another, so one delivery never holds
more than one of the privileged pool's 5 connections. Each scheduler tick re-arms deliveries still false, 30 s to 10 min old (partial index on `received_at WHERE NOT run_armed`), so a transient failure
heals and a permanent one stops retrying; in that time its healthy siblings may run again on the same rows, inside the limits above. Exceptions that remain: the verdict denies the pipeline, the guard's
retries run out, arming fails for 10 min, or steady dataset writes keep pushing a run of a pipeline that reads both (today's behaviour). One timing exception for dataset writes: when a delivery lands between
the claim and the record of a dataset write's run AND that run is then handed back or rejected, the retry is due as the table says, not at the active run's end or the Retry-After.

**D8. Engine.** `EnginePreReadOps` gets a `PreRead.WebhookRows(text)` read before the claim, as `dataset` is; the claim is computed
from a scan of the text (parsed tree plus kept rows), and rows go through `flattenedRows`. Uncapped by `rowCap`, as csv
and dataset are, because ingest already bounds rows and bytes: a run never silently drops rows a post was told were
stored. `KnownLocalKinds` gains `webhook`; `PipelineCostInputGathering` adds its row counts. `isLive` is false. The flag does not gate reads: nothing leaves the server.

**D9. Kind plumbing.** `WebhookSourceConfig(rootSelector)`, `WebhookSource`, `ConnectorTransport.Push` ("push"), static registry metadata, brand
`webhook` ("Incoming webhook", generic `webhook` icon) after `s3`. `SourceWebhookOps` holds create and preview; infer, test, refresh and config edit
refuse with fixed text. Preview reads through the engine's own path (`loadRowsWithStats`, as `SourceSampleService` does), so the pre-read, the claim taken before the parse and the
flattening of D8 are the only way stored text is ever parsed; it returns the first 10 rows, and a refused claim is the existing busy `503`. Every other
arm sits next to `S3Source`; enumerate with `git grep` before editing (plus the kind list in `EngineSourceLoadOps`' unsupported-kind text), and leave out what is about a remote read.

**D10. Frontend.** `BRAND_FORMS.webhook` with a small form (name, optional selector) and `ownsFooter`; `WebhookDeliverySection` in the detail panel (URL
from `apiOrigin`, falling back to `window.location.origin`). The token lives in component state only, never Redux. `SourceDetailPanel.tsx` (387 lines) and
`dataSource.ts` (380) take one line each or are split.

**D11. HEL-2239** is on main (`c150c80cd`): merge it before evaluation and follow its guard spec. D5 and D7 never read a list off a source row; ours is at most 1,000 columns.

**D12. No accepted delivery is one that can never run.** Ingest refuses only that. A delivery that is fine by itself and passes a
limit only together with a certain pipeline (a join, an added column, a wide pivot) is accepted, and the run shows its usual message.
Below, every limit a run, a preview or an Output applies to stored rows; "alone" means a source with no steps and one table Output,
nothing else running. Sizes are bounded by ingest: 2 MiB body, 10,000 rows, 1,000 columns.

| Limit (where) | Reached by an accepted delivery alone? | What happens, or why it cannot |
| --- | --- | --- |
| Row width, `RunLimits.MaxRowRenderChars` 2,000,000 (`PipelineRunExecutor.refuseOverPostWalkBudget`, `PipelineRunBackfill`) | Yes: long parent names over many fields, one long string, one long array | Refused at ingest, `422`, by the engine's own flattening, measure and constant (`WebhookPayloadReader.fitsARun`) |
| Rows claim larger than the whole rows pool, 352 MiB (`EnginePreReadOps.preReadClaim`, `loadPreRead`; preview and run) | No | The claim is largest for one-digit values, one in two bytes: about 255 MiB (`measurements.md`). `WebhookDensestDeliverySpec` runs that shape on the production pool |
| Rows pool busy (`SourceRowsPool`) | Not alone | Other reads hold it: the busy `503`; a retry succeeds. Not this class |
| Finished run's cells, `MaxPostWalkCells` 3,900,000 (`RunLimits.postWalkCells`) | No | At most about 420,000 leaves (5 bytes each at least) and 10,000 rows of 6 cells, held plus one copy: under 1,000,000. Pipeline-dependent: added columns, several large Outputs |
| Live cells, `MaxLiveCells` 2,600,000 (`EngineTreeWalkOps.memoryViolation`) | No | Checked after a step only, and the source frame is under 600,000. Pipeline-dependent: join, explode, many branches |
| Node rows, `MaxNodeRows` 100,000 (`RowBudget`) | No | At most 10,000. Pipeline-dependent: join, `splittext` |
| Step text, `MaxStringChars` 1,048,576 (`StringBudget`) | No | Only text a step creates. A stored string past it runs. Pipeline-dependent: `compute`, `stringops`, `cast` over a long string |
| Flattening: 1,000 columns, names sharing a hash code, repeated nested names (`JsonFlattener`, run by `flattenedRows`) | No | The same function refuses them at ingest; the digest check proves the stored rows are the ones it judged |
| Snapshot write: batches of 1,048,576 characters (`NodeSnapshotOverwriteOps.batchesOf`) | No | A wider row is a batch of its own, bounded by the row width above |
| Snapshot read: numbers of 400 characters (`StoredJson.ParserSettings`) | No | A cell's number is a double, about 330 characters at most; arrays and maps are strings |
| Output history summary: 20 columns, 200 points, 256-character x values (`OutputSummaryReducer`) | Yes | Truncates |
| Output history reading: numbers in the stored summary (`OutputRepository.jsObjectColumnType`) | No, since run 13 | `jsonb` writes `1e150` in full, past the default parser's 100 characters, which answered `500`; now read with `StoredJson.ParserSettings` |
| Payload history writing: 1,000 rows, 1 MiB (`NodePayloadHistoryRepository`, opt-in) | Yes | The payload is skipped with a warning; the run succeeds |
| Payload history reading: numbers in the stored rows (`NodePayloadHistoryRepository.findById`) | No, since run 13 | The same fault and the same setting. It also reads dataset rows, alert values and thresholds, and insight citations |
| Column lists and analyze (`SchemaReadLimits`, `StoredSchemaLists`) | No | At most 1,000 columns and a few million name characters, far under the pool. Over 640,000 name characters the list is read under a claim |
| Auto-run cost verdict, `MaxAutoRunRows` 10,000 (`PipelineCostEstimator`) | No | A delivery holds at most 10,000. Pipeline-dependent: more than 20 steps |
| Draft preview of an unsaved pipeline: 4 MiB request, 1,800,000 cells, 20,000 rows (`DraftPreviewLimits`) | Cells and rows: no. Request: a sample of long names can pass it | Not a run: the editor shows its usual `413`; the saved pipeline previews and runs. Pipeline-dependent otherwise |

## Risks / Trade-offs

- [Replace churn: at the limit one source writes 60 MiB a minute of WAL and dead rows] → 30 a minute, 2 MiB, TOAST compression,
  flag off. Measure table size after 100 maximum posts and record it.
- [A sender behind a shared proxy exhausts an address budget] → 600 a minute, configurable; a refusal carries `Retry-After`.
- [Limits are per instance] → at most double, as every other limiter.
- [Senders that can only sign (HMAC) or set no header cannot use it] → non-goal; say so in the docs.
- [Auto-run load from frequent posts] → D7a, the cost verdict and the HEL-505 run guard.
- [At `LOG_LEVEL=DEBUG` Slick prints bound values, so the token HASH appears, as session and PAT hashes do] → production runs INFO; the raw token is never a bound value.
- [A password reset stops deliveries silently] → the detail panel says there is no active token and how to make one; the reset notice and docs say it too.

## Migration Plan

V170 only, additive (two tables, the partial index on `run_armed`, `armed_by_delivery` and `not_before` on `pipeline_auto_run_debounce`, the kind check), tested through the real chain as a non-superuser under FORCE RLS. Re-check the number on
`origin/main` before merge. Rollback: turn the flag off; to remove, delete `webhook` sources, drop both tables and the column, re-add V169's constraint.

## Planner Notes

Self-approved: the name "Incoming webhook" and existing "run hook" wording kept apart; token minted by its own call, so the shared create response holds no secret;
session-only minting (a PAT must not mint a longer-lived credential); revocation at password reset (the HEL-1716 rule for PATs); a run reads stored rows with the flag off;
selector not editable (as gcs and s3: create a new source); `helio-mcp` untouched. Row storage (D1) was approved by the driver on 2026-12-24.
