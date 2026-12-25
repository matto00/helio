## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed `a883bab25ccf344a756d22bb55ac7bcd1add67cc` against live base `c150c80cd8b7e280230e60391283bfe1d7315e38`.

### Phase 1: Spec Review — FAIL
Issues:
- "Deliveries are bounded before they are expensive" is not met on the real server for a body sent without a declared length in
  one HTTP chunk over 1 MiB (Change Request 1).
- Everything else is met: AC1 to AC6, the task list, V170 as the only migration (still free on `origin/main`), flag off for
  every tier, `helio-mcp` untouched, no append, dedupe or replay. Constraints C1 to C7 are honoured in the diff.

### Phase 2: Code Review — PASS
Gates, all rerun by me on this commit:

| Gate | Result |
| --- | --- |
| `npm run lint`, `format:check`, `typecheck`, `check:schemas`, `check:openspec`, `check:scala-quality` | exit 0 |
| `npm test` (2 workers) | 1,425 + 13,823 passed |
| `npm --prefix frontend run build` | exit 0 |
| `sbt testOnly`: `*Webhook*`, `api.routes.sources`, `services.sources`, `services.ratelimit` | 1,329 passed |
| `infrastructure.persistence`, `services.pipelines` | 2,258 passed |
| `services.auth`, `api.routes.auth`, `api.routes.googlesheets`, `domain.features`, `domain.engine` | 2,643 passed |
| `domain.connectors`, `api.http`, `api.{ClientIp,CspReport,ApiRoutes,ApiToken,AuditMutation,SourceConfigEdit}*` | 2,291 passed |
| `e2e/hel604-webhook-source.spec.ts` | 3 passed |

Backend: 8,521 tests, 0 failures. I did not run the rest of `testFull` (the other `api.routes` packages, assistant, panels,
dashboards, storage and so on). For those I only read the executor's shard logs (15,262 passed in total). The only backend
change after `f94f8e9b0` is one test in `WebhookPipelineRunSpec`. I did not run `hel2181` or `hel2216`, which this change edits.

Security review, by reading the code and probing the live server:
- **Token life.** 32 bytes from `SecureRandom`; only the SHA-256 is stored; the value is in one `201` with `no-store`; never in
  Redux, storage or the URL. The server log of my run held no token. Create and revoke need a session. Create takes `users FOR
  SHARE`, then the live session, then the source, then the token; reset takes `users FOR UPDATE` and deletes in its own transaction.
- **Refusals.** Nine raw-socket cases (none, wrong, another source's, unknown source, `<token>` in brackets, wrong type,
  unparseable content type, cookie only, token in query) gave one identical status line, headers and body, `Date` aside.
- **Owner context.** The path id is compared, never queried. The write runs through `withUserContext(owner)`, and both tables
  have FORCE RLS. The non-superuser migration spec covers it.
- **Write.** One transaction: source lock, token re-check and stamp, delete, insert, schema. The lock order is consistent with
  rotate, revoke and reset; I found no cycle.
- **Bounds.** Slot, body and parse holds are released on success, refusal, timeout and failure (`transform` on both levels).
- **D7a.** Rows not armed by a delivery take the same `GREATEST(fire_at, new)` and the same re-arm as before. The advisory lock
  is its own statement inside `withSystemContext`'s transaction. The existing dataset debounce specs are not in the diff.
- **File lengths.** Largest touched files: `RlsPolicyGuardSpec` 397, `ApiRoutesTree` 390, `dataSource.ts` 389. None passes 400.

Issues: none blocking.

### Phase 3: UI Review — FAIL
Servers ran from this worktree on 6036/8943 with `webhookSource=owner` for my run only, and are stopped.
- The happy path, the token status error with Retry, focus moves, labels, both themes and no sideways scroll at 1440, 1100,
  768, 430, 390, 360 and 320 are fine. No console errors outside the failure I forced.
- The source name is lost on phones (Change Request 2). Evidence:
  `/home/matt/Development/helio/.concertino/runs/HEL-604/evidence/e2e-evidence/HEL-604/page-light-390.png`

### Overall: FAIL

### Change Requests

1. **A body in one chunk over 1 MiB is refused `400 "The body could not be read"`, although it is within the limit.**
   Measured on the real server with Node's `http.request`, a valid token and no `Content-Length`:

   | Body | Sent as | Answer | Spec |
   | --- | --- | --- | --- |
   | 1.5 MiB | 64 KiB chunks | 200 | 200 |
   | 1.5 MiB | one chunk | **400** | 200 |
   | 3 MiB | 64 KiB chunks | 413 | 413 |
   | 3 MiB | one chunk | **400** | 413 |

   The size threshold points to Pekko's default `max-chunk-size` of 1 MiB (I did not trace the exception): the entity stream
   fails and `WebhookIngestRoutes.read` maps every other failure to `ReadFailed`. A Node sender that writes its
   JSON in one call hits this, gets a permanent-looking error, and its rows are never stored.
   - Raise `pekko.http.server.parsing.max-chunk-size` to at least 2 MiB in `application.conf`, with a comment giving the reason.
     It applies to every route, so check that no other route relies on the 1 MiB chunk limit.
   - Answer `413`, not `400`, when a single chunk is over the server's chunk limit.
   - Add a test on a REAL bound server (as `WebhookIngestHeaderLogSpec` does; the route kit never parses chunks), red first:
     1.5 MiB in one chunk is `200`, 3 MiB in one chunk is `413`.

2. **The source name is cut to almost nothing on a phone. It has to be fixed here.**
   `frontend/src/features/sources/ui/SourceDetailPanel.css:69` (`.source-detail-panel__type`, `flex-shrink: 0`) and the
   `__title-row`. Width left for a name that needs 190 px:

   | Viewport | Incoming webhook | Text/Markdown | Cloud Storage | REST API |
   | --- | --- | --- | --- | --- |
   | 390 | **53** | 70 | 81 | 108 |
   | 360 | **23** | 40 | 51 | 78 |
   | 320 | **0** | 0 | 11 | 38 |

   The executor is right that the layout is older, and Text/Markdown already reaches 0 at 320. But this label is the longest
   and makes the common widths the worst. `CONTRIBUTING.md`, Follow-ups rule 2, puts a one-round fix on the same code in the
   current PR. The top bar still shows the name, so this is a small defect, not a blocker by itself.
   - At phone width, let the title row wrap so the name gets its own line and the chip goes below it (or an equivalent that
     keeps the name readable). It should apply to every kind, with desktop unchanged.
   - Extend the e2e layout test: at 390 and 320 a name like "Warehouse order events" is not truncated beside the chip, and
     there is no sideways scroll.

### Non-blocking Suggestions
- `SourceRefreshPreviewOps.scala`: the fallback text "preview is only supported for rest_api, sql, bigquery, gcs and s3" now
  omits `webhook`.
- `upsertWebhookTokenIfSessionAlive`: from reading the code, a source deleted between the ownership check and the insert would
  fail the insert and answer `500` instead of `404`. Very narrow; `lockSource`'s result could decide it.
- `origin/main` has moved by one commit (`a1e7600e2`, HEL-2256). Merge it before the final gate and re-check V170.
