## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD `a1ea601c7a0207b3ac99cc79ba3dfdca1b280bc2`. The review base, resolved live, is `4f50199c2b88e85197c31e4825711aa8fe3b555a`, and origin/main has not moved past it.

Two commits are new since the evaluation-2 PASS on 00011ff0e:
- d723728ff: a plain merge of origin/main 4f50199c2 (HEL-2227).
- a1ea601c7: a split of `data-source.schema.json`, plus three SKIP-set entries in the drift check.

V168 is still free on origin/main. Raw output from this cycle is in `/home/matt/Development/helio/.concertino/scratch/HEL-564/eval3/`.

### Gates (fresh runs in WORKTREE_PATH)

| Gate | Result |
| --- | --- |
| `sbt testFull`, 6 shards, lane DB | 1350 suites, 14708 tests, **0 failed** (the 22 cancels are assumption skips) |
| `npm test`, 2 workers | root 140 suites / 1423 tests pass; frontend 1375 suites / 13764 tests pass. Every test that reads `data-source.schema.json` is in this run. |
| `npm --prefix frontend run build` | passes |
| `npm run typecheck`, `format:check`, `check:openspec` | clean |
| `npm run check:schemas` | clean |
| `npm run check:schemas:selftest` | passes |
| `eslint --max-warnings=0`, every changed .ts/.tsx/.js/.mjs file | clean |
| `npm run lint` | fails only on the rendered `scripts/concertino/**` files (CON-313); none of them is in this diff |
| e2e, dev project, lane backend with `gcsSource=owner` | `hel564-gcs-source` and `hel2216-feature-flag-sheets-tile` both pass, 2/2 |

The tests that read `data-source.schema.json` are:
- `helio-mcp` `pagingRelay`, `inferredSchemaSeam` and `inferredSchemaNote`;
- the frontend `restPagination.guard`;
- the backend `InferredSchemaSeamSpec`, `RowCapSeamSpec` and `PagingSeamSpec`. The backend ones resolve `https://helio.local/schemas/...` refs locally, so the new sibling refs are exercised.

**Skipped hooks (CON-185):** a1ea601c7 was committed with `-n`, and its commit message says so (the CON-313 rendered-script lint failure). The merge commit d723728ff runs no pre-commit hook. My gate runs above cover both.

### Verification of the points raised

1. **The merge kept both sides.**
   - Compared with `4f50199c2`, the only lines removed from any file HEL-2227 touched are this PR's own intended edits:
     - the README's transport list, now with `object_storage`;
     - `SourceConfigEditService`'s constructor, now `derivation` and then `featureGate`;
     - `SourceService`'s `featureGate` and `configEdit` lines.
   - HEL-2227's `derivation: SheetsRequestDerivation` parameter is intact. `configEdit` passes both `sheetsDerivation` and `featureGate`.
   - The gcs branch (flag check first, then the "create a new source" refusal) is intact.
   - `GcsSourceServiceSpec`'s config-edit test now passes `on.sheetsDerivation`. It passes: 403 `FEATURE_OFF` when the flag is off, 400 when it is on.
2. **The split preserves the wire shape.**
   - **Structurally equal.** I compared each moved branch (`GcsSourceResponse`, `BigQuerySourceResponse`, `SqlSourceResponse`) with its old `$defs` entry, ignoring `$schema`, `$id`, `title` and `description`. All three are equal. The SQL branch differs only in its ref text: `#/$defs/InferredFieldResponse` became `data-source.schema.json#/$defs/InferredFieldResponse`.
   - **The rest of the union is untouched.** Every remaining `$defs` entry is unchanged, and only those three were removed.
   - **Behaviourally equal.** I wrote a probe, `eval3/schema-probe.cjs` (Ajv 2020, every `schemas/**` file registered by `$id`). It validated 11 sample responses against the union at HEAD and at a detached checkout of 00011ff0e, which I removed afterwards. The outputs are identical: `probe-pre.txt` and `probe-head.txt`.
     - These samples are valid: a gcs response with `format` and `rowCap`; BigQuery; SQL with `tlsMode`, `rowCap` and a full inferred field.
     - These are rejected: gcs carrying `serviceAccountKey`; gcs with a bad format; gcs without `clientEmail`; BigQuery with an extra `credentialId`; a SQL inferred field that is malformed; a SQL inferred field missing `displayName`; a SQL `tlsMode` of `off`; an unknown type `s3`.
3. **The SQL `inferredSchema` ref is equivalent.** The "missing `displayName`" sample is rejected at HEAD. That proves the cross-file ref to `InferredFieldResponse` resolves and is enforced, as the local ref was before.
4. **The SKIP set does not reduce drift coverage.**
   - `checkSchemaFiles` (`scripts/check-schema-drift/case-classes.mjs`) diffs only each schema file's top-level `title` and `properties` against a case class. It never walks `$defs`.
   - So while the three branches were `$defs` inside the skipped `DataSourceResponse`, they were never checked.
   - The drift check reports the same coverage before and after the split: "186 checked across 87 protocol files" on 00011ff0e (in a detached checkout, removed afterwards) and on HEAD.
   - The executor's reason for skipping them rather than checking them is correct. `type` is injected by `dataSourceResponseFormat.write`, and the case classes do not have it as a field, so checking them would fail.
5. **File length.** `data-source.schema.json` is 362 lines, down from 439 on main and 468 before the split. The new files are 31, 39 and 46 lines. No code or schema file this PR creates or grows exceeds ~400 lines. `PipelineRunService.scala` is at 400, the same as on main.
6. **The `DataSourceRoutesRowsAppendSpec` order dependence is unchanged.** At HEAD, `testOnly SourceSameHashRequestRoutesSpec DataSourceRoutesRowsAppendSpec` still fails the same way: `None was not equal to Some("Identifier")` at line 79. Evidence: `eval3/append-samehash-head.txt`. In the full sharded run the spec passes (shard 3). This matches my cycle-2 reproduction on origin/main 44937da21 and the executor's on 4f50199c2. It is a defect on main, not this change; the follow-up triage item (BUG, Medium) raised in evaluation-2 still applies.

### Phase 1: Spec Review — PASS
Issues: none. The non-retired CONSTRAINTS C1–C5 still hold after the merge and the split:
- C1: V168 only.
- C4: the flag gating is intact.
- C3: the key never reaches the wire. The gcs response schema still forbids `serviceAccountKey`, as the probe shows.

### Phase 2: Code Review — PASS
Issues: none. The merge resolution is minimal and the split behaves the same as before.

### Phase 3: UI Review — PASS
This cycle has no frontend change; the trigger is `schemas/**`. Both flag e2e specs pass on HEAD against a lane backend with `gcsSource=owner`. I stopped the servers I started with `stop-servers.sh`, and both ports no longer answer.

### Overall: PASS

### Non-blocking Suggestions
- The new `sql-source-response.schema.json` description says only "split out to keep that file small". The other two carry a ticket note, and one line of context would match them.
- The evaluation-2 suggestions still stand: the generic Test connection message on a 400, the SourceDetailPanel Preview for `gcs`, the run test's `LocalFileSystem(Paths.get("/"))`, and recording the exact D4(a) mutation.
