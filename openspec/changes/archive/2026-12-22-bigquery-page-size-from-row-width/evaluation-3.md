## Evaluation Report — Cycle 3, re-review after a base update (evaluation-3.md)

Reviewed HEAD: fe563c26aba88ef8c2819ca1db163aa5d5e2e65c. Base: 8969f98fea5a28c3f74cb8ef3b98adf093f9a74e (origin/main,
resolved live, HEL-2216). This is not a FAIL cycle. It re-checks the squash, the archive step and the merge of
origin/main against evaluation-2's PASS at 56c87fa3a.

### Phase 1: Spec Review — PASS

- **The squash preserved the reviewed work.**
  - The tree of 4c3944f85 is byte-identical to the tree of a132e0bad (both are 8d659a077...).
  - a132e0bad differs from the reviewed 56c87fa3a only by `evaluation-2.md` and `skeptic-final-1.md`.
  - `git diff 56c87fa3a 4c3944f85 -- backend` is empty.
- **The archive step (c8e01a6e8) is correct.**
  - Every change file is a 100% rename into `openspec/changes/archive/2026-12-22-bigquery-page-size-from-row-width/`.
  - `files-modified.md`, the executor's handoff file, was deleted.
  - `openspec/specs/bigquery-connector/spec.md` gained the two new requirements, "Pages are sized to stay under the page
    limit" and "The row estimate is measured, with a margin". Their scenarios include the non-Latin-1 one.
  - The appended text matches the change's spec delta exactly (a `diff` from the first new requirement to the end is
    empty).
  - The spec's `## Purpose` is the existing real text, with no "TBD" anywhere in the file.
  - `npm run check:openspec` is clean.

Issues: none.

### Phase 2: Code Review — PASS

**The merge (fe563c26a) is clean and does not interact with this change.**
- The diff of HEAD against main, minus the README, is byte-identical to this change's own diff against its old base
  (`ed3de9e81..c8e01a6e8`; `cmp` found the two diffs identical). So the merge added nothing to this change's paths and
  changed nothing in its code.
- **README.** This change and HEL-2216 share one file, `backend/src/main/scala/com/helio/domain/connectors/README.md`.
  - The two edits are in different hunks: this change's BigQuery paging paragraph is at about l.81-87, and HEL-2216's
    Google Sheets feature-flag sentence is at about l.193.
  - The merged file holds both, unchanged.
- **`SourceReadLimits.scala`.** HEL-2216 changed only an import and `isLimitError`, which now also matches
  `FeatureFlags.GoogleSheetsOffMessage`.
  - `BigQueryReader` passes any `isLimitError` text through whole, as before, and the Sheets message can never come from
    a BigQuery reply.
  - No constant this change uses was touched: `DefaultRowCap`, `BigQueryReadBudgetBytes` and the page and total message
    prefixes are the same.
- HEL-2216's other files (feature flags, Sheets routes and services, auth payloads, ApiRoutes wiring) do not touch any
  BigQuery code or `RestRequestIssuer` / `RestPagedFetch`.

**Fresh gate evidence on fe563c26a** (`HELIO_TEST_JVM_XMX=2g nice -n 19 sbt -J-Xmx3g`):
- **The whole connectors package:** `testOnly com.helio.domain.connectors.*` exited 0 with 1,495 succeeded, 0 failed
  (3 gated cancels). Raw output:
  `/home/matt/Development/helio/.concertino/scratch/HEL-2218/eval1/cycle3-connectors.txt`.
  - It includes every BigQuery spec: WideRead, PageSize, RowEstimate, RowEstimateMargin, ReadHeap, ReadTotalLimit,
    ReadFlow, HeldRows, ConnectorDriver and the others.
  - It includes `RestPagedFetchDeadlineSpec`.
  - The page counts and stop points are unchanged from cycle 1: S8 asks 1001,4871x4,4516 in query mode and
    1001,4882x4,4472 in table mode; W8 takes 7 requests in each mode; S9 stops at 24,670.
- **Specs that cover the touched code from outside the connectors package, plus HEL-2216's own specs:** exit 0, 872
  succeeded, 0 failed (4 gated cancels). Raw output:
  `/home/matt/Development/helio/.concertino/scratch/HEL-2218/eval1/cycle3-related.txt`. They are:
  - the RowCap specs (`RowCapReadPathsSpec`, `RowCapRunSpec`, `RowCapWritePathsSpec`, `RowCapCreateAndSampleSpec`,
    `RowCapSeamSpec`);
  - the `SourceReadLimits` specs;
  - the SchemaUnit run-claim specs and `SchemaReplyFixedHeapSpec`;
  - `InProcessPipelineEngineConnectorsSpec` and `PipelineRunServicePersistedTruncationSpec`;
  - all of `com.helio.services.sources.*`, `com.helio.api.routes.googlesheets.*` and `com.helio.domain.features.*`;
  - `FeatureFlagWiringSpec`, `FeatureFlagPayloadConsistencySpec`, `ConnectorBrandRoutesSpec`, `ConnectorRoutesSpec`
    and `GoogleSheetsConnectorRoutesSpec`.
- **What I did not re-run:** a full 10-shard `testFull` on the merged head. Evaluation-1 ran one on this change's code
  (14,498 passed), and HEL-2216 is green on main. The merge adds no code to this change's paths, so I judged the
  targeted runs above sufficient. PR CI on the merged head runs the full suite.

**Hooks:** nothing new to disclose. I made no commits; the orchestrator commits this report.

Issues: none.

### Phase 3: UI Review — N/A

This change is backend-only. The merged HEL-2216 commit touches frontend files, but they are already reviewed and merged
on main, and this change adds no UI trigger path.

### Overall: PASS

### Non-blocking Suggestions
- The README's pointer reads "`measurements.md` of the change `bigquery-page-size-from-row-width`". That file now lives
  under `openspec/changes/archive/2026-12-22-bigquery-page-size-from-row-width/`. The HEL-2211 sentence just above says
  its own measurements move to the archive; saying the same here would help a reader find the file.
- Evaluation-2's non-blocking items still apply:
  - the missing space after `=` in `BigQueryWideReadSpec.scala:24` (`hundred =Table(`);
  - the awkward nested brackets in the long-text total comment in `BigQueryMeasuredShapes`;
  - the stop-point explanation the PR should carry.
