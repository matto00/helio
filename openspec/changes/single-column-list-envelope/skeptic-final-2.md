## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed head `4949589ce45be12bd0a5d64eee10066aa2177858`, base `a3fb755b5b13deef09d952ece02c445dfc3e6d4b` (resolved live; equal to `origin/main` after a fetch).

### What I verified (with evidence)

**The delta since round 1 is as claimed.** `git diff 1b781562b HEAD` holds the `answerCreate` doc comment in `SourceRoutes.scala` and the round 1 report, nothing else.

**The new comment is true.**
- REST: `buildRestWritten` passes the unit to `connector.inferSchema` and to the save (`saving`), so it is charged.
- SQL: `createSqlWritten` only calls `unit.sqlRowsClaimOr(...)`, which returns the service's own claim while the unit is not open. Nothing opens it.
- BigQuery, GCS and S3: the routes discard the unit (`answerCreate(_ => ...)`).

**One copy on the wire.** `SchemaShells.created` always strips both lists and places one marker: `inferredSchema.fields` when that object is present, otherwise `source.inferredSchema`. All five create branches use `answerCreate`; the config edit uses `SchemaShells.created`. A search of `backend/src/main/scala` finds no other route that answers with `CreateSourceResponse`.

**Still streamed.** `SchemaHold.held` builds `HttpEntity.Default` from the chunk iterator, with the length from the counting pass. For a unit that never opens, `remainingOpen` is the full 80 s, so the 60 s send deadline applies.

**Apply, list and refresh unchanged.** The diff does not touch `source`, `applied`, `combined` or the services. A guard test pins the apply body's list. There is no migration in the diff.

**Deployed helio-mcp.** At `152b27fdd`, `95cec30cf` and `helio-mcp-v0.1.0` I read the mapping: each relays `source: raw.source` and `inferredSchema: raw.inferredSchema ?? null`, and `source.inferredSchema` occurs nowhere in `helio-mcp/src`. Which version is live is not known from here.

**Web client.** All five `httpClient.post("/api/sources")` create calls and `patchSourceConfig` go through `withSourceColumns`. An older backend's non-empty source list wins, so a rollback works.

**Contract.** The JSON schema's `if`/`then`, SKILL.md and the three spec deltas state the same rule. The server spec writes the shared fixture; the web client and helio-mcp tests read it.

Runs by me on this head:

| Run | Result |
| --- | --- |
| `sbt testOnly`: SchemaJsonStream, SourceConfigEditRoutes, CreateEnvelopeWire, BigQueryCreateRoute, GcsCreateRoute, S3SourceRoutes, StoredSchemaReadSite, SchemaHold, SchemaHoldCreate, SchemaHoldMarkerLog | 45 passed, 0 failed, 0 canceled |
| `frontend` jest, `sources/services` | 5 suites, 38 passed |
| root jest, helio-mcp `updateDataSource` and `bigQuerySource` | 3 suites, 51 passed |
| `check:schemas`, `check:openspec` | clean |

sbt reported 100% cache hits, so compilation came from its cache of these same inputs; the tests themselves ran.

### Not done in this round
- No UI run. The only change since round 1's live run is a comment.
- No full backend, frontend or e2e suite, no lint. PR CI has to cover the merged tree.
- The byte measurements (130,886,863 to 65,443,584), the mutation runs and the helio-mcp probe were read in `measurements.md`, not repeated.

### Verdict: CONFIRM

### Non-blocking notes
- `evaluation-2.md` is untracked in the worktree, as is this report; commit both with the delivery artifacts.
