## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `a5dc7f6b0fabe55cbd2906e699317163c2511586` against the base resolved live by `resolve-review-base.sh`: `af2a9bbeaa4202f63c9ce7df8748910acccf4d63`. A fresh fetch shows origin/main is still at that commit. The branch is not on the remote (`git ls-remote` returns 0 heads).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY`.
- **Scope:** I read `git diff --stat` over 86 files.
  - Backend main changes are limited to `api/` (ApiRoutes plus 4 new holder and tree files, README, a comment in `package.scala`), `api/protocols/{assistant,pipelines,sources}` and `domain/model`.
  - Outside the backend main tree:
    - the golden spec and its fixture;
    - `OutputKindDriftSpec`;
    - the schema-drift scripts;
    - one weights row;
    - two comment-only edits (`frontend/.../auditEvent.ts`, `helio-mcp/src/apiTypes/sources.ts`).
  - No 5a, 5c or 5d file is touched, and neither is any HEL-1961 file.
- **Line counts:** I ran `wc -l` on every touched non-openspec file. All are 388 lines or fewer, except `backend/project/test-suite-weights.tsv` (951, a data table that gained one row). The largest new file is `ApiRoutesTree.scala` at 369.
- **Protocol splits: pure moves.**
  - My own multiset comparison of non-blank lines (base original vs. remaining file plus new files) found **zero** base-only lines for DataSourceProtocol, PipelineAnalyzeProtocol, PipelineStepProtocol and PipelineProtocol. The head-only lines are only package, import and HEL-1983 comment lines.
  - The trait section of each of the 4 protocol files is byte-identical to base, and so are their import lists (`diff` returned empty).
  - None of the new files has an `implicit` member.
  - Each new file keeps every wildcard import its base file had. The dropped imports are all explicit single names, so a dropped name that was still used would fail to compile; it cannot silently rebind.
  - Collision check: no type name in `api.protocols.{pipelines,sources}` is also defined in `com.helio.domain`, `com.helio.domain.model` or the `domain` package object.
- **Domain model split:**
  - Multiset check over `model.scala` and `PipelineStep.scala` against the 11 head files: the only base-only line is the one doc comment re-pointed to `PipelineOutputModels.scala`.
  - Collision check: no domain.model type name collides with a class in the spray-json 1.3.6 jar or in `domain.steps` (which is wildcard-imported by the new `PipelineStepKind.scala`).
  - `PanelType`, `DataFieldType` (with `CanonicalWireValues`) and `OutputKind` stay in `model.scala`. `PipelineStep.Registry` stays in `PipelineStep.scala`.
- **ApiRoutes:**
  - Every base non-import line appears in the head files, once `private[api]` is normalised to `private`. Base-only lines: zero.
  - The ordered list of val/def names from base lines 246-914 equals the concatenation of Core, Pipeline and Service wiring (difflib). The only differences are `log` moving to the ApiRoutes class and the per-holder `ec`/`mat` duplicates, both derived from `system` exactly as at base (`system.executionContext`, `SystemMaterializer(system).materializer`).
  - The `val routes` expression (base 915-1197) is identical to `ApiRoutesTree` from line 86, modulo indentation (`diff` showed only the closing brace).
  - The holders have no implicit except private `ec`/`mat`, so the tree's `import core._ / pipelines._ / services._` adds no implicit to its scope.
  - No `getLogger`/`getClass` outside the one `ApiRoutes` logger, and no `this` or `classOf` in base 246-1198.
  - The six public vals keep their base type annotations (`runRegistry` and `pipelineRunService` stay inferred, as at base) and forward the same instances. `routes` is still the last val evaluated.
  - The holders do not mix in JsonProtocols and use no spray-json (grep), so no format moved.
- **AssistantProposalToolSchemas is byte-identical:**
  - I checked out `0f874e339` in a detached worktree. Its main sources are identical to base (`git diff af2a9bbea --stat -- backend/src/main` is empty), and it contains the golden spec and fixture. Running the golden spec there passed 7/7, so the fixture really does match base output.
  - At HEAD, `testOnly com.helio.api.protocols.assistant.* OutputKindDriftSpec *PatchSetTargetKindsSchemaGuardSpec` ran 6 suites and passed 67/67, including the golden spec.
  - Multiset check on the assistant files: the base-only lines are only `private val X` / `private def enumSchema` declarations, now `private[assistant]` in the helper objects, plus one import and one comment.
- **Re-pointed readers are live:**
  - `check-schema-drift.mjs` at head reports `169 checked across 81 protocol files` and `14 surfaces`. At base it reports 169 across 72 files and 14 surfaces; the 9 extra files are exactly the new ones.
  - I ran my own mutations in a disposable head worktree, now removed:
    - Renaming `"summary"` in `AssistantProposalPatchSetSchemas.PatchSetSchema` made the check fail, naming `summaryX` and `summary`.
    - Renaming the `PipelineProposalSourceSchema` val made it throw.
    - After restoring both, it was green.
- **Text drift guards** that read `model.scala` and `PipelineStep.scala` all pass:
  - frontend `canonicalFieldTypesDriftGuard` and `stepNarrowing.upsertSource` (2 suites, 23 tests);
  - root-jest `helio-mcp/.../canonicalColumnTypesDriftGuard.test.ts` (1/1).
- **Before/after full-suite records:**
  - `diff baseline-full-names.txt after-full-names.txt` shows only the 7 golden test names added.
  - The per-suite diff shows only the golden suite.
  - The canceled-marker lines are identical.
  - Each shard summary has `allMatch=True` with XML counts equal to the logged counts.
  - That run was at 052358d5d. The two later commits change only the `ec` type annotations (to `ExecutionContextExecutor`, the type already inferred), visibility (`private[protocols]` to `private[assistant]`) and comments (I checked the `git diff 052358d5d HEAD` source lines).
- **Live boot at HEAD:** I ran `start-servers.sh` with the lane DB, then `assert-phase.sh servers`, which printed PASS.
  - `/health` returned 200.
  - `/api/dashboards`, `/api/pipelines`, `/api/assistant-models` and `/api/data-sources/csv-limits` returned 401 when unauthenticated.
  - The CORS preflight returned 200.
  - A bad login returned 401 with `{"message":"Invalid email or password"}`.
  - I stopped the servers with `stop-servers.sh`.
- **Parent epic id:** 0 hits in `git diff af2a9bbea...HEAD`, 0 in commit messages af2a9bbea..HEAD, and 0 in the untracked `evaluation-2.md`. The id survives only in the history of `0f874e339`. The branch has not been pushed, and the Delivery squash collapses it.
- **UI:** no frontend code changed (one comment only), so there was no design judgment to make.

### Verdict: CONFIRM

### Non-blocking notes
- `evaluation-2.md` says the e2e smoke was "11/11", but `evidence/e2e-smoke.txt` records 7 passed. The evidence file is the record; this is a narrative inconsistency only.
- Delivery must run `squash-branch.sh` before the first push. Otherwise the parent epic id is published through the history of 0f874e339.
- The golden spec writes its fixture from its constructor when `HELIO_GOLDEN_WRITE` is set (noted by the evaluator too). This is harmless, but a dedicated generator would be cleaner.
