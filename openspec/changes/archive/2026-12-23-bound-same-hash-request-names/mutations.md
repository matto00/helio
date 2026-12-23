# Mutations (HEL-2221)

Each mutation was applied to the finished code, the named specs run (`testOnly`), then the mutation was reverted. Raw output is kept in the lane scratch dir (`mut1.txt` to `mut4.txt`).

| # | Mutation | Specs run | Result |
| -- | -- | -- | -- |
| M1 | `PipelineStep.rawConfigProblem`: drop `RequestNameLimits.rawProblem` | StepSameHashRoutesSpec | 4 of 6 fail (rename boundary, cast/aggregate boundary, 16,000-key CPU, stored-config duplicate 422) |
| M2 | `RequestNameLimits.readStringMap`: TreeMap branch disabled (`if (false)`) | StepSameHashRoutesSpec, SourceSameHashRequestRoutesSpec | 1 of 11 fails: REST headers/parameters refusal measured 1120 / 920 ms (budget 400) |
| M3 | `StepCodecUtil.stringMap`: TreeMap branch disabled | StepSameHashRoutesSpec, DraftPreviewSameHashSpec | 1 of 9 fails: stored-config GET 1860 ms (budget 400) |
| M4 | Checks removed together: REST `namesProblem` in `build`, static columns, schema-edit fields, draft-preview frame rows, pipeline-create client ids | all three specs | 6 of 14 fail (REST boundary and CPU, static, schema edit, frame row, client ids) |

All mutations reverted; the final run is `green-run.txt` (14 of 14 pass) and a later run including `RequestNameLimitsSpec` (366 of 366 pass).

## Cycle 2 (evaluation-1 CR3, S1, S2)

All thirteen applied together to the committed code (1bdba96b4), the eight new or changed route specs run once (`mut5.txt` in the lane scratch dir: 14 passed, 16 failed), then reverted with `git checkout -- backend`. Each row names the spec test that went red.

| # | Mutation | Spec test that went red |
| -- | -- | -- |
| M5 | `OutputConfigValidation.validate`: fieldMapping check returns no problem | OutputSameHashRoutesSpec (POST create with nine slot names / nine column names; PATCH) |
| M6 | `FormPanel` sourceField check disabled | FormPanelSameHashRoutesSpec (nine same-hash sourceFields) |
| M7 | `PanelService.submitForm` values check disabled | FormSubmitSameHashRoutesSpec (nine same-hash value names) |
| M8 | `PanelRoutes` multipart part-name check disabled | FormSubmitSameHashRoutesSpec (multipart with nine part names) |
| M9 | `PipelineShapeService.expand` jsonProblem returns none | ShapeSameHashRoutesSpec |
| M10 | `DraftCallerNames.check` call removed from `DraftDiff.plan` | DraftSaveSameHashSpec (nine ids; nine trimmed ids; the 16,000 probe) |
| M11 | `ProposalStructureOps.validateSteps` client-id check removed | ProposalSameHashRoutesSpec (validate-proposal client ids; apply-proposal client ids share it) |
| M12 | `PipelineProposalAnalyze.analyzeProposal` client-id check removed | ProposalSameHashRoutesSpec (analyze-proposal nine ids; the 16,000 probe) |
| M13 | `PipelineProposalService.paginationProblem` namesProblem removed | ProposalSameHashRoutesSpec (inline REST headers and parameters) |
| M14 | `DataSourceCsvTextCreateOps.createCsv` override check disabled | SourceSameHashRequestRoutesSpec (CSV multipart fieldOverrides) |
| M15 | `RestApiConfigPayload.validateTuning` namesProblem removed | SourceSameHashRequestRoutesSpec (bare-url infer and test) |
| M16 | S1: `DraftCallerNames.names` without the trimmed forms | DraftSaveSameHashSpec (trimmed ids) |
| M17 | S2: `DraftPreviewRequestDecoder.frameKeysProblem` removed | DraftPreviewSameHashSpec (rows each under the limit; across frames) |

Red-first evidence for the cycle 2 fixes that were real defects (`red-run-cycle2.txt`, run on the cycle 1 code with the new specs copied in: 5 of 15 fail): analyze-proposal answers 200 after 5470 ms CPU for 16,000 same-hash client ids; a draft save with ids that share a hash only after trimming is saved (S1); rows each under the limit but together over it are previewed (S2); the duplicate-name message was sorted ("a, b") instead of first-repeat ("b, a") (CR5).

## S3 (analyze-proposal static columns and step config names)

`red-run-s3.txt` is the raw runner output on 1bdba96b4 (the code without the fix) with the three new `ProposalSameHashRoutesSpec` cases: 3 of 9 fail (analyze-proposal answered 200 for nine same-hash static columns, for nine same-hash rename keys, and for five columns plus four keys that together pass the limit). That run is also the mutation: `ProposalClientIds.checkAnalyze` is what the fix adds. After the fix the spec passes (28 of 28 with the two existing analyze-proposal specs).

Parity found by reading and pinned by the same spec: `validate-proposal` and `apply-proposal` already refuse nine same-hash static columns (400, through `PipelineRootDryRun` / `createStatic` -> `validateStatic`) and step config names (`validateStructure` -> `rawConfigProblem`, 422). The MCP tools reach only these routes: `analyze_pipeline_proposal` -> `POST /api/pipelines/analyze-proposal`, `apply_combined_proposal` -> `POST /api/proposals/apply` -> `CombinedProposalService` -> `PipelineProposalService.validate`/`write` (same structure, static and REST checks). helio-mcp is untouched.

## Final gate round 1 (skeptic-final-1 CR1): the rename-order spec

The old spec (`a->b, b->c, x->y, y->x, m->n, q->r`) resolved identically in Scala's HashMap order and in sorted order, so an always-TreeMap decoder stayed green. Replaced by an order-dependent chain `a->e, e->b` plus three filler entries on the row `{a:1, e:2, k1:3, k3:4, k5:5}`: in HashMap order (`e, k5, a, k1, k3`) the result is `{b:2, e:1, k2:3, k4:4, k6:5}`; in sorted order it is `{b:1, k2:3, k4:4, k6:5}`. The expected row is a literal from the UNMODIFIED code (ed3de9e81) and is asserted through both decode paths: `RenameConfig.decode` (`StepCodecUtil.stringMap`) and `RenameConfig.format.read` (`RequestNameLimits.readStringMap`).

| Run | Raw output | Result |
| -- | -- | -- |
| unmodified main (ed3de9e81, detached worktree, spec copied in) | `order-spec-main.txt` | passes, so the expectation is main's behaviour |
| always-TreeMap in `StepCodecUtil.stringMap` (`if (true || ...)`) | `order-spec-mutation-stringMap.txt` | red at StepSameHashRoutesSpec.scala:113 (the text decode) |
| always-TreeMap in `RequestNameLimits.readStringMap` (`if (true || ...)`) | `order-spec-mutation-readStringMap.txt` | red at StepSameHashRoutesSpec.scala:115 (the format read) |

Both mutations are reverted.
