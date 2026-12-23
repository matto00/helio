## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `faa0146bdfb44a74fc6f98fa3e9e3375b21a7bf5` (commits 4c97627a5 red, faa0146bd implementation) against base
`ed3de9e817d526f75b3065b17c3eec04ff837a70` (resolved live with resolve-review-base.sh).

### Fresh gate evidence (my own runs, in WORKTREE_PATH)

- `sbt testFull`, all 1,320 suites, in 8 CI-style shards (`HELIO_TEST_SHARD_INDEX=0..7 HELIO_TEST_SHARD_COUNT=8`,
  `nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`, each shard 271-306 s): **14,463 succeeded, 0 failed**, 22 canceled
  (the usual assume-guarded ones). Raw output: `/home/matt/Development/helio/.concertino/scratch/HEL-2221/eval-shard0.txt` .. `eval-shard7.txt`.
- `DataSourceRoutesRowsAppendSpec` ran in shard 3 and passed, "apply display name overrides to the committed DataType"
  included. The executor's one failure (`inferredSchema` None, its shard1 ran 1,891 s under load) did not reproduce. The
  diff only adds a refusal that a single override name cannot trigger. **Not a regression.**
- The new probes in the same full run (with three other lanes on this desktop): the worst single run was 310 ms, and the
  worst min-of-3 was 230 ms (16,000 same-hash headers), against a 400 ms budget.
- Hook steps by hand: `check:scala-quality` clean, `check:openspec` clean, `format:check` clean, `check:schemas` clean.
- Root `eslint .` (`-f json`): 34 errors, **all** in gitignored rendered `scripts/concertino/**/*.cjs` (9 files). No
  frontend file changed. The CON-313 `git commit -n` claim is **verified**, and both commit messages disclose it (CON-185 satisfied).

### Phase 1: Spec Review — FAIL

Issues:
1. **Task 3.2 is ticked but not done.** D4 names FillNullStep:143 (`mutable.Map` keyed by caller-chosen fill columns,
   looked up per row on every run) and the FormSubmission/FormSchemaConsistency `groupBy`/`distinct` sites. None of them is
   changed, and enumeration.md still lists FillNullStep:143 as a D4 site. OutputRowsQueryParsing:77 ("changed only if
   trivial") is not examined either, and nothing records why.
2. **D6 site missing: `POST /pipelines/analyze-proposal`.** D6 lists PipelineProposalAnalyze:121 as needing the client-id
   check. That route (PipelineRoutes.scala:55-58 -> PipelineService.analyzeProposal -> PipelineProposalAnalyze.analyzeProposal)
   never calls `validateStructure`, so the new `ProposalStructureOps.validateSteps` check never runs for it.
   `steps.map(_.clientId).toSet` (:121), `rootKeys.zip(...).toMap` (:66) and the `projections` map keyed by clientId still
   hash 16,000 same-hash client ids with no refusal. This finding comes from reading the code. I did not measure it,
   because that would need a new spec. It is the same immutable-HashSet collision-node quadratic that the
   pipeline-create probe measured at 3,030 ms on main.
3. **Tasks 1.2 and 1.3 are ticked but incomplete** (see Phase 2, item 2). Missing are the draft-save client-id probe and
   boundary test that both tasks name, the stored config read through analyze/run/undo (only GET is probed), and the
   bucket-sharing variant for D4 sites. Task 5.2 ("drop each family's check") covers only 4 of the roughly 12 families.
4. **Planning artifacts do not match the implemented statuses.** D7 lists shapes under `400` ("every non-step family
   (sources, datasets, outputs, form panels, shapes)"). The code answers `422` (PipelineShapeService.scala:57), which
   follows D7's own rule (the route's existing status, because `shape.expand` errors are already 422), and SKILL.md says
   422. Fix the design text, not the code. enumeration.md also has no rows for shape params, form panel
   sourceField/submit values/multipart part names, or proposal step configs, although task 1.1 required every site with its status.

Passed: AC1 (apart from item 2), AC2 for the tested families, AC5 (SKILL.md line present and accurate apart from the
D7 text drift), AC6 (no migration). No scope creep. The C1 constraint is honored: the check runs first in
`rawConfigProblem` only, which is reached only through ClientWrite, PipelineCreatePreflight, ProposalStructureOps and
duplicate. `validateRawConfig` is untouched. Output `RestorePriorStored` and draft undo (`allowExplicitIds`) skip the
check. The stored REST decode (`build(write = false)`) never refuses. Both decoders build a TreeMap only when `tooManySameHash` is true.

### Phase 2: Code Review — FAIL

Issues:
1. **Fix-in-PR file length (CONTRIBUTING.md "A change that pushes a source file past ~400 lines splits it in the same PR";
   the brief's Fix-in-PR rule).** `backend/src/main/scala/com/helio/services/pipelines/draft/DraftDiff.scala` grows from
   396 to 401 lines (402 by check:scala-quality's count).
2. **Several new refusals are untested, so a mutation that drops them goes green.** No spec covers any of these checks:
   - `OutputConfigValidation.validate` fieldMapping (OutputConfigValidation.scala:652-654)
   - `FormPanel.fieldErrors` sourceField (FormPanel.scala:384)
   - `PanelService.submitForm` values (PanelService.scala:122-123)
   - `PanelRoutes` multipart part names (PanelRoutes.scala:182)
   - `PipelineShapeService` params (PipelineShapeService.scala:57)
   - `DraftCallerNames.check` (DraftDiff.scala:91)
   - `ProposalStructureOps.validateSteps` client ids (ProposalStructureOps.scala:118-120)
   - `PipelineProposalService.paginationProblem` inline-source headers/parameters (PipelineProposalService.scala:164-168)
   - `DataSourceCsvTextCreateOps` CSV overrides (:27-28)
   - `validateTuning` (bare-url and ephemeral infer/test path, SourceConfigPayloads.scala:176)

   Each needs at least the 8-accepted / 9-refused boundary with status and no name quoted (task 1.3, AC4).
3. **Ordinary-request drift (AC4 "exactly as before").** `AnalyzeWithAiConfig.scala:72` changes the order of the
   duplicate-name message. Before, `names.diff(names.distinct).distinct` listed repeats in first-repeat order. Now
   `DistinctNames.duplicates` sorts them, so `["b","a","b","a"]` gives "a, b" where it used to give "b, a". The other
   `duplicates` sites either sorted already (FormPanel, Single/TimeSeriesShape, DraftDiff) or used HashMap order
   (DatasetSchemaMigration), so those are fine.

Passed:
- Refusal message (RequestNameLimits.scala:273) quotes no name and does not start with `HeaderSameHashPrefix`.
- Body is always `ErrorResponse{message}`.
- Statuses: 422 on rawConfigProblem routes and shapes; 400 elsewhere.
- `readStringMap`'s ordinary branch is `fields.map` on a value typed `Map`, the same construction as spray's
  `mapFormat`. The rename chain/swap spec passes on main and on HEAD.
- Encoded JSON is unchanged for ordinary maps.
- `RenameConfig`/`CastConfig` hand-written formats keep the missing-member text. Nothing in `src/main` reads
  `DeserializationException.fieldNames`.
- `orderParentsFirst` keeps children in order (`merge(old ++ new)`).
- No inline FQNs. scala-quality is clean.
- No dead code.

### Phase 3: UI Review — N/A

No `frontend/**`, `schemas/**`, `openspec/specs/**` or ApiRoutes.scala change. No servers were started.

### Overall: FAIL

### Change Requests

1. Bring `backend/src/main/scala/com/helio/services/pipelines/draft/DraftDiff.scala` back to at most 400 lines, keeping
   behaviour the same. For example, move the new `orderParentsFirst` java.util grouping, or the duplicate-key checks,
   into `DraftCallerNames.scala` or a new small helper.
2. Close the analyze-proposal gap: run the same client-id check (`RequestNameLimits.problem(steps.map(_.clientId) ++
   roots.flatMap(_.clientId))`, 400) at the start of `PipelineProposalAnalyze.analyzeProposal`, before :66/:121. Add a
   route spec that sends 16,000 same-hash step client ids to `POST /pipelines/analyze-proposal`: red on ed3de9e81, under
   budget after, plus 8/9 at the boundary.
3. Add boundary route specs (8 accepted, 9 refused, the D7 status, `ErrorResponse`, no name in the body) for each family
   in Phase 2 item 2:
   - Output fieldMapping (POST/PATCH output)
   - form panel sourceField (POST /api/panels), form submit values (JSON) and multipart part names
   - shape expand params (422)
   - draft save client ids (400)
   - proposal step client ids and inline REST `headers`/`parameters` (validate or apply)
   - CSV `fieldOverrides` (multipart create)

   Then add a mutation per family to mutations.md, showing the matching spec goes red.
4. Do D4 at FillNullStep.scala:143: replace `mutable.Map.empty[String, Any]` with a `java.util.HashMap` and keep the same
   results. Examine FormSubmission/FormSchemaConsistency and OutputRowsQueryParsing:77. Convert each site, or write in
   enumeration.md why it is safe, and untick 3.2 until one of the two is done.
5. Keep the AnalyzeWithAiConfig duplicate message in its old order. Use a first-repeat-ordered variant (for example a
   `LinkedHashSet` for the duplicates) or keep the old expression after the same-hash check, so AC4's "exactly as before" holds.
6. Update the planning artifacts:
   - design.md D7: shapes answer 422, by the route-existing-status rule.
   - enumeration.md: add rows with statuses for shape params, form panel sourceField/submit/multipart, proposal step
     configs and analyze-proposal.
   - tasks.md 1.2/1.3/3.2/5.2: tick only what is done.
   - measurements.md: add the new probes.

### Non-blocking Suggestions

- CPU-probe flake risk: budget 400 ms. The worst min-of-3 on this loaded desktop was 230 ms, and the worst single run
  310 ms. A slower CI core (about 1.3-1.5x) would put the headers probe at roughly 300-350 ms min-of-3, which is tight but
  usually passes. The mutations show unfixed costs at 920 ms or more (M2 parameters), so a budget near 600 ms would keep
  every mutation red and add headroom.
- The chain/swap spec drives `RenameStep.apply` directly with a `JsObject` built from a HashMap. A route-level variant
  (POST the step, then run or preview it) would also pin the wire-parsed (TreeMap-fields) path.
- `DraftDiff.scala:170` sorts `dup` again (`.toVector.sorted`), but `duplicates` already returns it sorted. This is harmless.
- Process: the executor's shard1 ran 1,891 s, past the 600 s Bash timeout (driver brief C5). CI-style
  `HELIO_TEST_SHARD_INDEX/COUNT=8` shards each finish in about 300 s on this machine. The lane DB `helio_hel2221` does not
  exist. The backend suite does not use it (DevEnv.testEnv is fixed), but any server start must create it first.

### Follow-up candidates (not filed)

- MINOR: stored legacy configs with same-hash rename or cast maps still cost per-row time on a run (the accepted
  residual in design.md Risks). Raise it only if a stored instance is ever found.
