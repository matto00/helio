## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD `aa05383c4e199e9897f770e60bce6a84a6a831d1`. The change dir is untracked, so I read the artifacts from
the working tree. Owner rulings 1-4 (2026-12-02) are binding and I did not reopen them.

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/per-source-row-cap/HEL-1012`.
- **Round-2 CR1 (preview permit scope and entry-point list): resolved.**
  - D5 now has a table of every public `RestApiConnectorDriver` entry point. I checked each one against the source:
    `fetch(config, ctx)` `:152`, `testConnection` `:187`, `inferSchema` `:207`, `inferSchemaForConnector` `:233`,
    `inferSchemaForResolvedConnector` `:248`, `fetch(config, maxRows, ...)` `:264`, `fetchEphemeral` `:328`,
    `testConnectionEphemeral` `:352` and `inferSchemaEphemeral` `:358`. The line numbers all match, and no public
    entry point is missing.
  - Preview moves to `fetchHead(config, n, ctx)`. That method runs fetch, `toRowsEither` and `take(n)` inside
    `withPermit`, so the post-release tail named in round 2 is closed. The only production caller of the raw overload
    is `SourceService.previewRest` (`SourceService.scala:471`), so the table's replacement plan covers it.
  - Test is exempt, and the reason is correct: `issueTest` calls `RestResponseReads.countWithinLimit`
    (`RestRequestIssuer.scala:125`), which counts bytes and never holds the body. Test still honours the per-source
    byte limit through D6.
  - The `inferSchema*` methods are permitted inside the driver and released at the schema. "Exactly one `withPermit`
    per read; issuer/paging layers never acquire" rules out nesting.
  - R6/M11 now cover preview, using an instrumented acquire/release-order gate.
- **Round-2 notes: all addressed.**
  - REST stored decode is named `toDomainStored`. D2 says it is `toDomain` minus the range checks, and that it keeps the
    `pagination`/`rateLimit`/`auth`/connector-id validation. Today `decodeRest` calls `RestApiConfigPayload.toDomain`
    (`DataSourceConfigCodec.scala:65`), so this keeps today's validation.
  - The standalone SQL MCP tool is named in D9: `writePipelineSteps.ts` zod schema `:33` and the by-name destructure at
    `:42-44`. Both are confirmed in the tree. Forwarding tests must drive the tool handler.
  - D4 must now state in `measurements.md` how the pool's share combines with the shares of `RunLimits` and draft
    preview.
  - D7 and D10 cover the `SampleMax` doc comment and the grep-proof explanation.
- **Round-1 items, re-checked against code rather than earlier narrative.**
  - CR1 (decode boundary): `decodeSql` already has the `DeserializationException` fallback (`:84-90`). D3's "type-parse
    at decode, range-check at use" is consistent with D1's `rowCap(ds): Either` / `bodyLimit: Either`, and R3b/M9 test
    it.
  - CR2: `UpdateDataSourceRequest(name: Option[String])` at `DataSourceProtocol.scala:164` confirms there is no config
    update route. Create-time-only is recorded as a non-goal, and the spec no longer claims an update path.
  - CR3: the run path holds the permit across pages and retries inside `fetch(config, maxRows, ...)`. Both
    `fetchWithRetry` and `fetchPaged` sit beneath it, at `:264-326`.
  - CR4: the S1/S2/S5@16/S5@8/S3/S4/S7 shapes, the held-reference sampling, and the decision rule with its explicit
    stop-and-report are all present.
  - CR5: D2 carries both fields into the assistant schema and the verified-config equality, and D9 enumerates the MCP
    forwarders.
  - None of these were reworded away. Each one has a concrete mechanism and a red test or mutation attached.
- **`MaxRunRows` readers** match the D1 repoint list. I grepped `PipelineRunSupport:63`, `PipelineRunQueries:215`,
  `CreateSourceEnvelope:80-93`, `DataSourceProtocol:248` and engine `:117,:229`.
- **The sample path** goes through the engine (`SourceSampleService.scala:127-134` calls `engine.loadRowsWithStats`).
  So it inherits the row cap and the driver-level permit, as D5's table says.
- **ACs to tasks and tests:**
  - AC1 (over-1000 run) is covered by R1.
  - AC2 (default exactly 1000) is covered by R2.
  - AC3 (loud 400, no clamping) is covered by R3/R3b and M2/M8.
  - AC4 (`truncatedReads` carries the effective cap and distinguishes it) is covered by R4 and M3/M4, including the
    secondary-read case.
  - AC5 (mutation red) is covered by M1.
  - AC6 (no new literal) is covered by the grep proof.
  - Schema and seam changes ship in the same PR (D9 / task 6.1).
- **Internal consistency:** the proposal, design, tasks and the three spec deltas agree on these points: defaults of
  1000 and 8 MiB, the 25,000 ceiling, the measured body ceiling, permit semantics, create-time only, and the legacy
  persisted default of 1000. I found no TODO/TBD placeholders. The two measured constants are deliberately deferred to
  task 1 and have an explicit decision rule and a stop condition (C5).

### Verdict: CONFIRM

Every numbered item from rounds 1 and 2 is resolved in substance. The design can be implemented as written, and each
acceptance signal is concrete.

### Non-blocking notes

- `fetchEphemeral` (`:328`) has no production caller. Its only in-tree caller is `fetchEphemeralPage`'s
  `fetchOverride` (test) branch, plus test specs. If the executor wraps `fetchEphemeral` itself in `withPermit`, it
  must not also wrap `inferSchemaEphemeral`. Otherwise the override branch nests two acquires, which deadlocks a pool
  of one in tests. The "exactly one `withPermit` per read" rule already forbids this. This note just records where the
  trap is.
- `SqlSourceConfigPayload.toDomain` returns a bare `SqlSourceConfig`, not an `Either`. For a wrong-typed stored
  `rowCap` to take D3's degenerate path, the type parse must throw `DeserializationException` specifically (for
  example via `deserializationError`), not some other exception. R3b's SQL case will catch this if it is wrong.
- `EphemeralRestConfig` needs a field (or a parameter) that carries the validated `maxResponseBytes`, for D6's "the
  ephemeral path passes the payload's validated limit". `RestEphemeral:14` is the place to do it. Note it in
  `files-modified.md`.
