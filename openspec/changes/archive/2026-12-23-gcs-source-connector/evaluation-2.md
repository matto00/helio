## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `00011ff0ec329866a612cbc56eff38e6033d7601`. It consists of:
- 83b769337: the fixes;
- d2525d701: a plain merge of origin/main at 44937da21, HEL-2221;
- 00011ff0e: the close-out.

The review base was resolved live as `44937da21425cb58ff242a69e5c07d8a536ac31f`.

Since then origin/main has gained one commit, 4f50199c2 (HEL-2227, Sheets request rebuild). It is not merged into this branch. Merge it before the final gate. V168 is still free on origin/main.

Raw output from my runs is in `/home/matt/Development/helio/.concertino/scratch/HEL-564/eval2/`.

### Gates (fresh runs on the merged HEAD, in WORKTREE_PATH)

| Gate | Result |
| --- | --- |
| `sbt testFull`, 6 shards, lane DB | 1346 suites, 14684 tests, **0 failed**. The 22 cancels are assumption skips. `DataSourceRoutesRowsAppendSpec` ran in shard 3 and passed. |
| `npm test`, 2 workers | root 140 suites / 1423 tests pass; frontend 1374 suites / 13754 tests pass |
| `npm --prefix frontend run build` | passes |
| `npm run typecheck`, `format:check` | clean |
| `check:openspec`, `check:schemas`, `check:scala-quality` | clean |
| `eslint --max-warnings=0` on every changed .ts/.tsx/.js file | clean |
| `npm run lint` | fails only on the rendered `scripts/concertino/**/*.cjs` files (CON-313). No file in this diff fails. |
| e2e, dev project | `hel564-gcs-source` and `hel2216-feature-flag-sheets-tile` both **pass** (2/2). Lane backend started by `e2e-backend.sh lane-start` with `gcsSource=owner`. |

Skipped hooks (CON-185): 83b769337 and 00011ff0e were committed with `-n` because of the CON-313 rendered-script lint failure, and the commit messages say so. My gate runs above cover their content. No undisclosed hook skip.

No changed file grows past ~400 lines. `PipelineRunService.scala` is at 400, unchanged from main.

### Cycle-1 change requests: verified closures

1. **C3 owner ruling: proof on the real key-load path — CLOSED.**
   - `GcsNoAmbientCredentialsSpec` no longer overrides `loadKey`. It builds the driver over a real `ConnectorCredentialRepository`: embedded Postgres, the real Flyway chain, real envelope decryption and real `ServiceAccountKey.parse`.
   - "Missing" is a credential id that has no row. "Undecryptable" is a row written under a different master key. "Malformed" is a stored non-key.
   - A new positive-control test shows that `GoogleCredentials.getApplicationDefault()` under the spec's ambient env does reach the stub (a `POST /token` is recorded). So when the refusal test sees zero requests, that means nothing was attempted, not that the redirect was broken.
   - The executor's note that the cycle-1 ambient file lacked `client_id` explains why the old mutation was inert.
   - The raw run `red-run/d4a-adc-mutation-in-loadkey.txt` is runner-written. It shows the refusal test failing with `List(Seen("POST", "/token", "", None)) was not empty (GcsNoAmbientCredentialsSpec.scala:134)`. The green run after revert (`d4a-green-after-revert.txt`) shows 4/4 passing.
   - One open point: in the red run, the source-scan test passed under the mutation. So the mutation text avoided the scanned names, probably by reflection, so that only the behavioural test was exercised. The commit does not record the mutation itself.
   - The behavioural closure does not depend on that. The positive control plus the un-overridden `loadKey` mean that any ADC or metadata fallback reachable from the key-load path would be recorded.
   - `GoogleServiceAccountToken.scala` is now in the D4(b) scan list.
2. **Announced submit refusal, e2e green — CLOSED.**
   - The create failure renders as `<p role="alert" tabIndex={-1}>` and takes focus after a refusal.
   - Verified live: after a refused create, `document.activeElement` is the `P[role=alert]` holding the curated message. The key field is empty. "SECRETFRAG" (the marker I put in the malformed key) appears nowhere on the page.
   - The `hel564` e2e passes.
3. **Run-path specs — CLOSED.** New `GcsSourceServiceSpec` cases cover a pipeline run over a stored `gcs` source:
   - It reads through `InProcessPipelineEngine.loadRowsWithStats`, returns the same 2 rows as preview, and the stub sees only GET requests.
   - With the flag off for the owner, the run fails with `SourceReadLimitException` carrying `GcsSourceOffMessage`, and `seenList` is empty.
   - The service-level "go off" test now asserts `seenList shouldBe empty`.
4. **Parquet — CLOSED, and production behaviour is unchanged.**
   - The new `protected def parquetChild` defaults to `ParquetChildProcess.Settings.Default`. `ObjectStorageRead.read` gains a parameter with the same default.
   - The 4-argument `ObjectFormatParser.parse(bytes, format, caps, child)` already existed on main with that same default.
   - `git diff 44937da21 HEAD -- backend/src/main/scala/com/helio/services/sources/formats/` is empty, so the parse layer is untouched.
   - Only the spec overrides the seam, with `ParquetTestSupport.settings` (the HEL-578 test class path).
   - The test reads `types_none.parquet`: 3 rows, GET only, and the media request is pinned to `generation=77`.
5. **Test connection and format select — CLOSED.**
   - `TestConnectionAffordance` now accepts `"gcs"`. `GcsSourceForm` renders the control and has a `Select` with the formats.
   - The detail panel shows `gs://bucket/key · Service account: <email>`, with a jest test that no key field renders.
   - Verified live: Test connection sends `POST /api/sources/test`.
6. **Inline FQNs — CLOSED.** `URLDecoder` and `Paths` are imported, and the code uses Scala's `StringBuilder`. A grep of the added Scala lines finds no inline FQNs.
7. **Vacuous test replaced — CLOSED.** The new test creates a BigQuery source through the generalised `insertWithCredential`. It asserts the key row is named `bigquery:<id>` and that the row is deleted with the source.
8. **Tasks and files-modified — CLOSED.** `tasks.md` has no unchecked items, and `files-modified.md` is updated. origin/main was merged at 44937da21. Note the new main commit above.

### The `DataSourceRoutesRowsAppendSpec` failure the executor saw: pre-existing on main, not this change

- **Reproduced in this branch.** `testOnly SourceSameHashRequestRoutesSpec DataSourceRoutesRowsAppendSpec` fails deterministically: "apply display name overrides to the committed DataType" gives `None was not equal to Some("Identifier")` at line 79. The same failure appears with the executor's neighbour set (9 suites).
- **Reproduced on origin/main.** The same two-suite command, run in a throwaway detached worktree at origin/main `44937da21` (removed afterwards), fails identically. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-564/evidence/.concertino/scratch/HEL-564/eval2/main-append-samehash.txt`.
- **Cause.** Running `SourceSameHashRequestRoutesSpec` (added by HEL-2221) earlier in the same test JVM makes the next suite's REST create come back without an inferred schema. The likely mechanism is state its 16,000-name REST creates leave behind for the shared test user, such as read slots or a pool. I did not establish the exact mechanism; it is outside this change.
- **Classification.** It is neither this change nor the merge resolution. It is a test-isolation defect on main that only fires when the two suites share a forked group in that order. That is why every sharded full run (mine, and CI's grouping) passed.
- **Next step.** Raise it as a follow-up triage item (BUG, Medium). It is not on the known-flakes list.

### Phase 1: Spec Review — PASS

Issues: none blocking.

- AC1–AC10 are addressed.
- C1: V168 is CHECK widening only, and applied on the lane DB again.
- C2: all four formats now ship and are proven.
- C3, C4 and C5 (owner rulings) are honoured. C4 was verified live again: tile hidden and create/infer/test refused while off; the tile and form shown for the owner tier when on.
- **SourceDetailPanel Preview says "Preview is not supported for Cloud Storage sources". It does not block AC1.**
  - AC1 requires that the rows be readable through preview, refresh and a run. The preview API (`GET /api/sources/:id/preview`) works for `gcs`; it is tested in `GcsSourceServiceSpec` "preview and refresh through the driver", and the run path is now tested too.
  - The panel's button only handles `csv`/`dataset`/`rest_api` and says "not supported" for `sql` and `bigquery` as well (`SourceDetailPanel.tsx:150-168`). This is the existing frontend convention for API-previewable remote kinds, not a gcs divergence.
  - It is listed below as a suggestion.

### Phase 2: Code Review — PASS

Issues: none blocking. The fixes are minimal and stay on the seams the design names. No change touches `services/sources/formats/` or `infrastructure/storage/`.

### Phase 3: UI Review — PASS

Run on DEV_PORT 5996 and BACKEND_PORT 8903, lane DB `helio_hel564`, with `gcsSource=owner`. I checked the shared browser was on port 5996.

- Both e2e specs pass.
- Owner flow: tile, form, format select and Test connection are present. A refused create gives an announced, focused alert. The key is cleared and never echoed.
- Console errors were only the expected 400 responses from my probes.
- Cycle 1 already checked breakpoints with no overflow. The cycle-2 layout change, a select replacing a text field, adds no width.

### Overall: PASS

### Non-blocking Suggestions

- **Test connection with a malformed key shows the generic "The connection test could not run. Try again."** The server's 400 carries the curated "The service-account key is not a valid Google service-account JSON key". BigQuery behaves identically today, through `connectionTestErrorText` on a 400. Surfacing a 400's `message` would help both kinds.
- **The SourceDetailPanel Preview button** could call `GET /api/sources/:id/preview` for `gcs` (and `sql`/`bigquery`), as it already does for `rest_api`.
- **The run test builds `new LocalFileSystem(Paths.get("/"))`.** The gcs path never touches it, but a temp dir from `TempDirectorySupport` would be safer.
- **The run test asserts row counts only.** Compare the rows themselves to make "same rows as preview" literal.
- **Record the exact D4(a) mutation** (the diff applied) next to the red run, so a reader can see why the scan stayed green.
- **Follow-up triage (BUG, Medium): the `SourceSameHashRequestRoutesSpec` → `DataSourceRoutesRowsAppendSpec` order dependence on main.** Evidence path is above.
