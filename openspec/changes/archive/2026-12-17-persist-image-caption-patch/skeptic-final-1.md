## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: `5b6fb6f1ab65226dea6450005f42ddd5bc0d6654` on `bug/image-panel-caption-patch/HEL-1588`.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/image-panel-caption-patch/HEL-1588`.
- **Live diff base:** `resolve-review-base.sh` exit 0, base `2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43` (origin/main tip).
  `git log base..HEAD` shows 4 commits: 55ca39835 (red) -> 536e2fcd7 (fix) -> 797f63271 (docs/sweep) -> 5b6fb6f1a (spec tightening).
  The only production change is `PanelRepository.scala` (+`r.imageCaption` / `row.imageCaption` appended to
  `configColumnsOf` / `configColumnValuesOf`, doc comment refreshed). Order is consistent in both tuples (last element).
- **Root cause is real and the fix hits both write paths:** `git grep configColumnsOf` shows exactly two writers,
  `PanelPatchOps.scala:56` (single PATCH) and `PanelMutationRepository.scala:156-157` (batch config patch); both use the
  shared tuple. `PanelTable` defines `image_caption` and `PanelRow.imageCaption`, so the missing tuple element was the
  sole reason the write dropped the caption. Domain decode (`ImagePanel.scala:83-88`) already decodes absent / null /
  blank correctly.
- **Red committed before implementation:** 55ca39835 contains only the two specs + change artifacts + `red-run.txt`
  (no main code); 536e2fcd7 holds the `PanelRepository.scala` change. `red-run.txt` is raw sbt output (sbt banner,
  logback init, Flyway lines, ScalaTest `*** FAILED ***` lines, `Tests: succeeded 3, failed 7`), not a summary.
- **Independent red reproduction (my own):** `git worktree add --detach` at base 2a037e2bb in
  `.concertino/scratch/HEL-1588/skeptic-final-red`, `git checkout 5b6fb6f1a --` the two HEAD spec files, ran
  `nice -n 19 sbt -J-Xmx3g "testOnly ...ImagePanelCaptionPatchSpec ...TypedConfigColumnsGuardSpec"`:
  `Tests: succeeded 3, failed 8` — guard fails with `HashSet("image_caption") was not empty`; caption spec fails 7/8
  (`Some("Old caption") was not equal to Some("New caption") (:65)`, `None ... Some("First") (:72)`, null/blank clears
  `Some("Gone") ... None` at :85, :90, :99, :104, :109); only leave-unchanged passes, as expected for a missing write.
  Worktree removed afterwards (`git worktree list` count 0). This is also the guard's mutation evidence: the guard is
  red exactly when a panels column is missing from the tuple.
- **Green at HEAD (my own run):** `testOnly` of ImagePanelCaptionPatchSpec, TypedConfigColumnsGuardSpec,
  ApiRoutesPanelContentAndRetiredSpec, FormPanelRoundTripSpec, PanelGroupBatchSpec,
  PanelPatchSingleTransactionGuardSpec, PatchSetUndoPanelDashboardSpec -> `Tests: succeeded 57, failed 0 ... All tests passed.`
  Specs use embedded Postgres (`ApplyProposalSpecBase.scala:112` `VerifiedEmbeddedPostgres`), no shared DB touched.
- **Hook steps (my own run):** `check:scala-quality`, `check:openspec`, `check:spec-structure`, `format:check` all rc=0.
  No JS/TS file is in the diff, so root eslint (CON-313, rendered scripts only) is irrelevant to this PR's files.
- **AC1** (PATCH set / null+blank clear / absent leaves): `ImagePanelCaptionPatchSpec` PATCH block, 5 cases, asserting
  the PATCH response AND a fresh `GET /api/dashboards/:id/panels` (and the export for the ticket repro). Met.
- **AC2** (backend test for set, clear, leave-unchanged alongside imageUrl/imageFit): the repro case asserts caption
  with imageUrl A->B and imageFit contain->cover; leave-unchanged case changes imageUrl. Batch path also covered
  (set, null, blank). Met.
- **AC3** (shared root cause): `ac3-sweep.md` lists every content field; I confirmed against `PanelTable` that the
  only non-allow-listed column absent from the tuple on base was `image_caption` (the guard's red names exactly one).
  `TypedConfigColumnsGuardSpec` derives columns from Slick `create_*`, so the sweep is mechanical, not asserted. Met.
- **helio-mcp seam:** `updateSchemas.ts:39-51` `buildUpdatePanelBody` copies `config` verbatim; `helioApi/panels.ts:105-106`
  `updatePanel` is a pass-through PATCH. Null/blank captions reach the REST route unchanged, so the REST route spec is the
  real wire. Claim holds.
- **API contract doc:** the SKILL.md PATCH entry now states per-field partial config, caption set / null-or-blank clear,
  same for `updateBatch` `fields:["config"]` — matches the behaviour my green run exercised.
- **File length:** `PanelRepository.scala` 391 lines (388 on base, under ~400); new specs 112 and 52 lines.
- **Migration:** none (column exists since V59 per Flyway log). **Processes:** no sbt/java process left running (`ps` empty).
- **UI:** no `frontend/**` change; UI/design review N/A.

### Verdict: CONFIRM

### Non-blocking notes

- The cycle-2 mutation evidence in `ac3-sweep.md` is prose, not verbatim output; my independent base-code run above
  reproduces the same failing lines (:65, :72, :85, :90, :99, :104, :109), so it is corroborated.
- `evaluation-2.md` is untracked in the worktree at the reviewed HEAD; the orchestrator should commit it with delivery.
- No follow-ups.
