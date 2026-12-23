## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: `c7a0af5c916a3242480075663b67e55d9300f3de` (HEAD = origin/main after a fresh `git fetch`). The change dir is
untracked planning output. Inputs: ticket.md, proposal.md, design.md, tasks.md, brand-check.md, the four spec deltas,
premise-validation.md, driver brief p564.txt, lane preamble. I read skeptic-design-1.md as a set of claims and judged the
current artifacts on their own merits.

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/gcs-source-connector/HEL-564`.
- **openspec**: `openspec validate gcs-source-connector --strict` printed `Change 'gcs-source-connector' is valid`.
- **V168 / C1**:
  - The highest migration on origin/main is `V167__add_bigquery_source_type.sql`. Its list is `('rest_api','csv','dataset','sql','text','pdf','image','bigquery')`.
  - The design's Migration Plan uses that list plus `'gcs'`, which is CHECK widening only.
- **Pekko 20 s request timeout**: `application.conf:13` says "The general `request-timeout` stays at Pekko's 20 s default".
  - D6 (15 s) and the spec ("shorter than ... 20 s") are consistent with it. **tasks.md 2.6 is not** (see CR1).
- **Parse-layer contract**: `domain/connectors/README.md:120-141` gives the order D2 follows: refuse over `maxBytes`, `withPermit(maxBytes, default)`, blocking call, `isLimitError`.
  - It also gives a worst case of 15 s for Parquet plus 30 s of permit wait.
  - `LargeReadGate.withPermit` (`LargeReadGate.scala:25-30`) releases on completion of the inner `read` future. An acquire that is still waiting keeps waiting up to its own 30 s timeout. This is the basis of CR2.
- **Egress seam (D3)**:
  - `ContentSourceEgressOps.validateAndResolve` and `ContentSourceSupport.pinnedPoolSettings` exist. Both take `resolveHost`/`isBlocked` seams.
  - `fetchUrl` (`ContentSourceSupport.scala:184-226`) has no headers. It shows the 2xx check, the `toStrict(..., limit)` and the cancel-unread pattern the design reuses.
- **BigQuery precedent (D4/D5/D6)**:
  - The only production construction is `ApiRoutesPipelineWiring.scala:97`, so one gated GCS construction covers the sample, service and engine/scheduled paths. It passes `sqlUrlResolveHost, sqlUrlIsBlocked`.
  - BigQuery's 30 s deadline and its `held` rows test seam are at `BigQueryConnectorDriver.scala:148-185`.
  - Config edit is refused at `SourceConfigEditService.scala:71`, and D5 mirrors it.
- **Flag / readiness (D7)**:
  - `FeatureFlagWiring.scala` has a readiness map for Sheets only, and adding `gcsSource` is a one-entry extension.
  - `MasterKeyProvider` needs `CONNECTOR_MASTER_KEY`/`_ID`, and CI and e2e workflows set both.
  - `scripts/e2e-backend.sh:73` passes `HELIO_FEATURE_FLAGS=googleSheets=owner`, and D7 adds `gcsSource=owner`.
  - `schemas/auth/user-features.schema.json` is open (`additionalProperties: boolean`), so the new flag needs no schema edit.
  - Round-1 CR4 is resolved.
- **Brand gating**:
  - `ConnectorBrandRegistry.visible` filters on `feature`.
  - `brandForms.ts` keys entries by brand id with an optional `feature`. `BrandFormProps = GoogleSheetsSourceFormProps`, which D7 widens.
  - The `gcs` brand id equals its kind, so `BRAND_FORMS.gcs` is the right client gate.
  - The brand delta's order (8 kind brands, `gcs`, `google_sheets`) agrees with D10.
- **Contract deltas (round-1 CR1)**:
  - connector-registry delta: 9 kinds, `object_storage` in the transport list, 9-entry MCP payload.
  - connector-spi delta: `object_storage` added.
  - D13 and task 2.13 add `object_storage` to `connector-brand-response.schema.json` and add a fixture-vs-schema test.
  - The other live specs that could pin kinds or flags (feature-flags, mcp-data-source-tools, data-source-persistence, frontend-data-sources-page) have no `bigquery`/kind enumeration that this change contradicts.
- **Ambient-credential proof (round-1 CR2)**: D4(a) now has these parts:
  - a loopback stub that serves as both the token endpoint (via the ambient key's `token_uri`) and the metadata host (`GCE_METADATA_HOST`);
  - an assertion of zero requests;
  - a named ADC-fallback mutation that must be shown red;
  - the positive `iss` check.
  - google-auth reads both env names through `System.getenv`. The env-mutation helper exists, but only as a private method in `GcsFileSystemSpec.scala:222-255` (see the notes).
- **File sizes**: `dataSource.ts` 399, `AddSourceModal.tsx` 386, `sourcesSlice.ts` 350, `SourceReadLimits.scala` 386 and `brandForms.ts` 24 match D11/D6. Task 6.1's size check covers growth.
- **AC coverage**:
  - AC1 → 2.9/4.2/4.8
  - AC2 → 4.1
  - AC3 → 4.4
  - AC4 → 4.2
  - AC5 → 4.3
  - AC6 → 2.8/4.5
  - AC7 → 2.11/2.12/4.6/5.1/5.2
  - AC8 → 3.3 + brand-check.md
  - AC9 → D3/D4 stubs
  - AC10 → 4.7
  - I found no task outside the ticket's scope.

### Verdict: REFUTE

The design is sound and the round-1 revisions are real. Two defects remain, and both sit on the deadline that round 1
made load-bearing.
- One is a direct tasks-vs-design contradiction. An executor working from tasks.md would bring back the 503 that D6 exists to prevent.
- The other is an under-specified interaction between the new 15 s deadline and the shared large-read permit, which D6 describes wrongly.

Both are cheap text revisions.

### Change Requests

1. **tasks.md 2.6 contradicts D6 on the deadline.** The task says "owner flag gate, **30 s deadline**". D6 says "One
   **15 s** total deadline ... Not BigQuery's 30 s: a create past 20 s would get the server's 503 instead". The spec
   requires a deadline under 20 s. The executor works from tasks.md, and a 30 s deadline copied from BigQuery is the
   exact defect round 1 refuted. Change 2.6 to "15 s total deadline (D6)".

2. **The deadline's interaction with the shared large-read permit is unspecified, and D6 misdescribes it.**
   - **What is wrong.** D6 says "held bytes and rows are dropped at the deadline". That cannot be true for the object's bytes or an in-flight parse:
     - `ObjectFormatParser.parse` is a blocking call. CSV/JSON run in-process, and Parquet waits on a child for up to 15 s. The deadline can stop waiting for them, but it cannot stop them.
     - `LargeReadGate.withPermit` (`LargeReadGate.scala:25-30`) releases the permit only when the inner read future completes.
     - An acquire queued when the deadline passes keeps waiting for up to 30 s. It then runs a full media read and parse that nobody is waiting for.
   - **What D6 must state.** Each point needs a test in 4.3/4.4, or a named existing test:
     - (a) The deadline wraps `withPermit` from the outside. The permit stays held until the inner stat/read/parse future finishes, so an abandoned read never runs outside the shared heap budget. A mutation that races the deadline inside the permit should go red.
     - (b) When the permit is granted after the deadline has passed, the read returns the timeout at once and issues no media request. This prevents a stream of timed-out creates from queuing full reads behind each other. BigQuery's `ended` check in `BigQueryReader.scala:63` is the precedent.
     - (c) Correct the sentence. Rows charged to `SourceRowsPool` are released at the deadline. Bytes and an in-flight parse are released when the parse returns, still under the permit.

### Non-blocking notes

- D4(a) says "the existing env-mutation helper". That helper is `private` in `GcsFileSystemSpec.scala`. Extracting it edits an uploads spec, and task 4.7 and AC10 promise no edits to it. Copy the helper into a new test-only helper instead. Also confirm that the reflective `System.getenv` write still works under this JDK's module flags before relying on it, as D4 already requires for any redirect that fails.
- The GCS client should take the same test seams BigQuery does: a base URL plus `resolveHost`/`isBlocked` from `ApiRoutesPipelineWiring`. Then 4.2 (only GETs) and 4.3 (streamed overrun) run against a loopback recording stub through the real client and `GuardedObjectFetch`, not a mocked `ObjectStoreClient` that would skip the code under test.
- proposal.md Impact lists `data-source.schema.json` but not `schemas/sources/connector-brand-response.schema.json`. D13 and task 2.13 already cover it, so add the name for completeness.
- For Parquet, a token exchange plus stat plus the child's 10 s clock and 5 s slot wait can exceed 15 s on its own, so large Parquet objects may time out routinely. The Risks entry accepts this. The README note should say so plainly.
- "Config edit flag check first" (D7): a PATCH that only renames (no `config`) must stay allowed while the flag is off, as the spec says. Put the flag check on the config branch of `SourceConfigEditService.patch`, not on the whole PATCH.
