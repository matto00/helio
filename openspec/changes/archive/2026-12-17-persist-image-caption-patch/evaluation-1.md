## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `797f632712b256b9debdccb04995b2df4c7f4de2` against live-resolved base `2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43`
(origin/main). Commits: 55ca39835 (red), 536e2fcd7 (fix), 797f63271 (sweep/docs).

### Phase 1: Spec Review — FAIL

- AC1 (PATCH set / null-or-blank clear / absent leave): PASS. Root cause confirmed: `image_caption` missing from
  `PanelRepository.configColumnsOf` / `configColumnValuesOf`, the tuple both `PanelPatchOps.scala:56` and
  `PanelMutationRepository.scala:156-157` write. One-line-per-tuple fix.
- AC2 (backend test for set, clear, leave alongside imageUrl/imageFit): PASS. No pre-existing route-level image
  PATCH spec exists (`git grep caption -- backend/src/test` finds none), so a new spec beside it is per design D3.
- AC3 (other content-panel fields): PASS. `ac3-sweep.md` lists every field; the guard spec makes "checked"
  mechanical. I re-derived `PanelTable` (PanelRepository.scala:364-390): 20 columns, 9 allow-listed, 11 in the tuple.
- Tasks all checked and match the diff. No scope creep. No migration, no route change, no API shape change.
- CONSTRAINTS in workflow-state.md: `[]` (nothing to honor).
- Issue (see Change Request 1): the spec delta `specs/image-panel-type/spec.md` keeps, and this change
  rewrites, three scenarios whose THEN clause is about the **PATCH response body** ("the response `config`
  includes `caption: "Source: NASA"`", "preserved in the response `config`", "the response `config` omits
  `caption`"), and adds the requirement sentence "a subsequent read ... SHALL return the same caption the PATCH
  response returned; a PATCH response that reports a caption the store does not hold is a defect". No committed
  test asserts the PATCH response body at all (`ImagePanelCaptionPatchSpec.patch` at line 28-29 checks only the
  status). My probe below shows that the response body was ALSO wrong on main and is fixed by this change, so this
  change alters observable response behaviour that its own spec scenarios describe, with nothing guarding it.

### Phase 2: Code Review — PASS (one test-coverage gap, reported under Phase 1 / CR1)

Fresh gate evidence (mine, not the executor's):

| Gate | Result |
| --- | --- |
| New specs on HEAD (`ImagePanelCaptionPatchSpec`, `TypedConfigColumnsGuardSpec`) | 10/10 green |
| Same specs on base `PanelRepository.scala` (throwaway detached worktree) | 7 failed / 3 passed, exactly the executor's red-run.txt: guard names only `image_caption`; 6 route cases fail with the old/none caption; "leave unchanged" passes (as expected) |
| Guard mutation: drop `group_config` from both tuples (via `git apply` in the throwaway worktree) | red: `HashSet("group_config") was not empty (TypedConfigColumnsGuardSpec.scala:37)` |
| Shard 1: `api.routes.panels.*`, `persistence.panels.*`, `domain.panels.*`, `domain.model.PanelSpec` | 39 suites, 475 tests, 0 failed |
| Shard 2: `api.routes.patchsets.*`, `api.routes.proposals.*`, `persistence.proposals.*` | 39 suites, 283 tests, 0 failed |
| Shard 3: `api.routes.dashboards.*`, `persistence.dashboards.*` | 43 suites, 327 tests, 0 failed |
| Shard 4: `ApiRoutesAclAndMeSpec`, `ApiRoutesAppearancePatchSpec`, `ApiRoutesImportRoundTripSpec`, `ApiRoutesPanelContentAndRetiredSpec`, `ApiRoutesPermissionsAndPublicSpec`, `AuditMutationInstrumentationBatchAndActorSpec`, `api.http.*`, `api.routes.mcp.*` (every other test file that references the PATCH/batch paths) | 24 suites, 347 tests, 0 failed |
| Hook steps applicable to a backend+docs diff: check:repo-integrity, format:check, check:schemas, check:spec-structure, check:openspec (+selftest), check:scala-quality, check:test-temp-dir-hygiene, check:no-credential-leak, check:ci-complete-needs | all rc=0 |

Not run (not applicable, no TS/JS/frontend file in the diff): lint, typecheck, npm test, frontend build, e2e.
Specs use embedded Postgres; no server was started and no real DB was touched by this review.

Checklist:
- Skipped hooks (CON-185): all three commits used `-n`; each commit message discloses it and names CON-313. Disclosed.
- File size: `PanelRepository.scala` 388 -> 391 lines (under ~400). New files 100 and 52 lines. OK.
- DRY / readable / modular: the fix reuses the shared tuple as designed (HEL-296). Doc comment's stale
  `PanelRepository.replace` reference corrected.
- Type safety: `TypedConfigColumnsGuardSpec.scala:31` casts `productIterator` elements with `asInstanceOf[Rep[_]]`
  and `:45` passes `null` for `appearance`; both are test-only, bounded, and fail loudly via `nameOf`'s `fail`.
  Acceptable.
- Guard design: derives columns from `baseTableRow.create_*`, so a new column on `PanelTable` fails it until
  classified; mutation-verified. Good.
- helio-mcp seam (D4) claim plausible and not contradicted; the REST route spec is the real-wire seam.
- API contract SKILL.md entry updated accurately.
- No dead code, no over-engineering.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file in the diff (spec deltas live under
`openspec/changes/**`).

### Response-body probe (the orchestrator's question)

Added (in a throwaway detached worktree only, since removed) two cases that PATCH and assert the **response**
`config`: set `"New caption"` and `caption: null`. On HEAD both pass. On base `PanelRepository.scala` both fail
(`Some("Old caption") was not equal to Some("New caption")`, `Some("Gone") was not equal to None`). So the skeptic's
claim holds: the 200 body re-reads the row and was wrong too. The fix corrects it, and nothing in the committed
suite would notice if the response were later built from something other than the stored row (or regressed
independently). Verdict: yes, the scenario needs a test. It is a few lines in the existing spec.

### Overall: FAIL

### Change Requests

1. `backend/src/test/scala/com/helio/api/routes/panels/ImagePanelCaptionPatchSpec.scala:28-29`: make `patch`
   return the response's `config` (`responseAs[String].parseJson.asJsObject.fields("config").asJsObject`), and in
   the PATCH cases assert it alongside the fresh read: "set a caption on a panel that had none" ->
   response `caption` is `Some("First")`; "leave the caption unchanged when caption is absent" -> response
   `caption` is `Some("Keep me")`; "clear the caption on null" -> response `caption` is `None` (optionally the repro
   and blank cases too). This covers the three response-body THEN clauses in
   `specs/image-panel-type/spec.md` and the new "same caption the PATCH response returned" sentence. Show it red:
   with `r.imageCaption` / `row.imageCaption` removed from the tuples the new response assertions must fail (record
   the mutation in ac3-sweep.md). No production code change.

### Non-blocking Suggestions

- The repro case PATCHes `imageFit: "cover"` over `"cover"`, so `imageFit` is never shown to change; consider
  creating with `"contain"` so the repro also proves `imageFit` is written.
- The batch cases cover set and null clear (what the spec delta requires); a blank-string batch clear would
  complete the "same absent / null-or-blank / value semantics" sentence.

### Follow-ups for triage

None.
