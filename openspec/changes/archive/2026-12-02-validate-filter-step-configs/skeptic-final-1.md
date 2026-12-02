## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `ee4ce7f8f62e54ecfaf167497c18be551e5a9d8d`. The base was resolved live with `resolve-review-base.sh`: `8d6033168141bfa17d09b4e6875b48ca10e7442e`, which is the merge base. Current main is `933101537`, and `git merge-tree --write-tree main HEAD` merges it CLEAN. Main's newer changes to `write.ts`, `read.ts` and `PipelineProposalService` do not touch the step-writing descriptions or the filter check.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed READY.
- **AC1, write paths.** I re-enumerated the step persistence calls myself; I did not take `write-path-enumeration.md` on trust. `PipelineStepRepository` `insertInternal*`/`updateInternal` and `PipelineDraftWrites.insertSteps`/`updateStepContent` are reached only from these places:
  - `PipelineStepWrites:38-39` (behind `checkUpdate`)
  - `PipelineCreateTransaction:152` (behind `PipelineCreatePreflight:157 rawConfigProblem`)
  - `PipelineStepCreate` (behind `checkAdd`)
  - the draft-save transaction (behind `DraftStepConfigs.validatedConfig`)
  - `PipelineProposalService:390`
  - duplicate, at `PipelineStepWrites:168`

  `insertRootStep` has no caller outside the repository. There is no raw-SQL write to `pipeline_steps.config`. Every client path runs `PipelineStep.rawConfigProblem`, which is `validateRawConfig orElse writeConfigProblem`, and `FilterStep.writeConfigProblem` = `FilterConfigProblems.problem`. I found no bypass.
- **AC1, analyze.** The `invalid-filter-config` warning is added only in `AnalyzeSchemaWarnings:167`. `StepConfigValidation`, `RunConfigGate` and `requiredConfigProblems` are untouched; the only filter check there is still the pre-existing combinator check. So runs, loads, scheduled runs and auto-runs are unchanged.
  - The engine's `evalCondition` returned `false` for an unknown operator before this change (`case _`), and it still does (`if (!SupportedOperatorSet.contains) false`). I diffed both versions.
  - The Spark path is not live. It used to interpolate `neq` into SQL, which would fail as a syntax error; it now throws a bounded error.
- **Specs, run fresh by me.** I ran `sbt testOnly` on the seven HEL-1766 specs: FilterConfigWriteProblem, StepTypeContractSeam, FilterConfigRestorePaths, FilterConfigWriteSurfaces, FilterConfigProposalAnalyze, DraftDiffFilter and DraftFilterUndo. Result: 49 succeeded, 0 failed, 7 suites. The live log showed embedded Postgres migrating to v151, so the tests really ran and were not replayed from cache.
  - The surfaces spec goes through the real `PipelineRoutes`/`PipelineStepRoutes`. It asserts 422, that nothing is persisted, and that the response does not contain `secret-value` or `secretfield`.
- **AC2, the description limit.** I read the installed binary myself (`grep -a`, read-only) at `/home/matt/.local/share/claude/versions/2.1.333`. It contains:
  - `function Jle(e=!1){return s.CLAUDE_CODE_MAX_MCP_DESCRIPTION_LENGTH??(e?Z3r:Q3r)}`
  - `Q3r=4096,Z3r=16384`

  This corroborates the 4096 cap claimed in `description-limit.md`.
  - Every step-writing tool description begins with `STEP_TYPES_PREFIX`. I checked `write.ts:393` and `:793`, `pipelines.ts:69`, `pipelineProposal.ts:124/176/214`, `combinedProposal.ts:58` and `refinement.ts:86`.
  - `describe_step_type` is registered in `server.ts` and returns the whole entry as a tool result, so it is not subject to the description cap.
  - The test caps the prefix at 2048, stricter than the measured 4096.
  - My fresh root jest run over `helio-mcp/src/tools` plus `server.test.ts`: 43 suites, 416 passed.
- **AC3.** `FilterStep.SupportedOperators` is owned by the engine. `AssistantStepSchemas`, `SingleRowShape` and the Spark path read it, and the shared fixture is pinned to it by `StepTypeContractSeamSpec`. There is no `neq` alias, which matches the engine.
- **AC4, restore paths.** `RestorePriorStored` is passed only by:
  - `PatchSetUndoRestorers:106/140`
  - `PatchSetApplyRollback:161/259`
  - draft-save undo (`DraftDiff` `allowExplicitIds`, set only by `DraftRestore:47`'s `DraftSaveMode.Restore`; the public save passes `DraftSaveMode.Public`)

  The object is `private[services]`, and grepping `com/helio/api` finds no reference, so no route or request body can reach it. `FilterConfigRestorePathsSpec` and `DraftFilterUndoSpec` seed a stored `neq` filter through the repository and assert it comes back as `neq` with status `restored`/`recreated`, never `unrecoverable`. Those specs are in my 49/49 run.
- **AC4, re-save.** When the draft save carries an untouched stored filter, it is skipped by a parsed-JSON comparison (`DraftStepConfigs.sameConfig`). The frontend sends `s.config` through unchanged (`pipelineDraft.ts:315 toDraftSteps`).
  - A step update that echoes the stored config is judged as a restore. The comparison is parsed raw JSON against `encode(existing)`, never a decode/re-encode of the input; m5 is the mutation that proves this.
  - Duplicating a legacy invalid filter returns 422. This is disclosed and follows the cast precedent.
- **AC5.** The filter editor jest run is fresh: 2 suites, 14 passed, including `FilterConfig.operatorsSeam.test.ts` (editor operators == fixture). The e2e `hel1631-draft-mode` saves a filter (spec lines 69, 129, 327). That run is the evaluator's (10/10, cycles 1-2); I did not rerun it, because no frontend behaviour changed after cycle 2.
- **AC6.** `red-backend.txt` is a real behavioural red: 21 failed before implementation. The MCP and seam reds are compile failures (missing module and missing member). Behavioural reds for those come from the recorded mutations (mcp-cut-filter-operator, mcp-groupBy-in-type-list, mcp-prefix-over-limit, m6, m8). The restore specs passed on the old code, which is correct, since they are guards; m3 and m4 show them going red. I read every mutation file. I did not re-execute the mutations, so they remain claims of the executor; they are consistent with the code I read.
- **Echo rule (HEL-1924/1937).** `FilterConfigProblems` echoes the operator only when it is 1-32 characters from `[A-Za-z0-9_ .=!+*/%&|~^:-]`. Excluded are `<>"'`, backtick and control characters. Unknown top-level keys are reported as a count, or by name only when the name is one of the vocabulary keys `field`/`operator`/`value`. A field value is never echoed.
- **AC7.** `stepTypeDocs.ts` documents `splittext`, `extractheadings` and `chunkbytokencount`, so HEL-617 is covered. The `chartOptions.bar.stacked` cousin is listed only as a follow-up.
- **C19.** I recomputed old→new line counts against `8d6033168` for every non-openspec file:
  - Shrunk: `DraftDiff` 443→396, `write.ts` 1186→1010, `server.test.ts` 468→383.
  - Unchanged: `PipelineAnalyzeProtocol` 459, `PipelineService` 475, `pipelineStep.ts` 838, `types.ts` 1553.
  - New files are all at or under 330 lines (`stepTypeDocs.ts` 330).
  - Only `helio-mcp/README.md` grew past 400 (540→541). CONTRIBUTING.md:24 sets the budget "per source file" and frames it as "propose a split". A markdown table is not a source file, so I accept the orchestrator's ruling.
- **UI.** The only `frontend/**` source change is one member added to the `AnalyzeWarningCode` type union, plus a comment reflow. There is no render-path change; the StepCard renders warnings by `message` through the existing HEL-1414 callout. I did not start servers. I inspected the evaluator's screenshot (`/home/matt/Development/helio/.concertino/runs/HEL-1766/evidence/.concertino/scratch/HEL-1766/eval-ui-1440.png`): the warning sits in the existing "Check before running" callout and does not change the layout. I make no new visual claim and found no design-standard divergence to judge.

### Verdict: CONFIRM

### Non-blocking notes

- A pre-existing echo remains on the same filter write path: `StepCodecUtil.unsupportedEnum` (StepCodecUtil.scala:198) echoes an unsupported `combinator` value unbounded (`'$value'`). This PR did not introduce it. Follow-up candidate under the HEL-1924/1937 rule.
- `serverToolNames.ts` holds test-only data under `src/`, so it compiles into `dist`. Its doc comment still says "the test below". Both were already noted by the evaluator.
- `add_pipeline_step` grew to about 24k characters. Under the 4096 cap a client sees only the prefix plus roughly the first per-type entries, which is why the lookup tool matters. That is acceptable by design D4.
- With a stored `neq` filter, the editor's operator select shows "Select...". This is pre-existing behaviour, and the warning text tells the user what is wrong.
- Follow-up candidates (not filed):
  - `chartOptions.bar.stacked` on `add_output`
  - concise `get_workspace_context` drops step configs
  - whether runs should refuse stored invalid filters
  - prod flat-shape residue
  - `filterSort.ts` (draft-preview evaluator) joining the seam fixture
  - the combinator echo above
