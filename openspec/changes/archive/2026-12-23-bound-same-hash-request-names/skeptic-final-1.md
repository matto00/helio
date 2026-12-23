## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `d4806fd1de149e4c8d45bf146049b2ca3b9b78ab`. The base was resolved live with `resolve-review-base.sh` and is `2b4ea63ee07ee109874fe93cad52d00b0d5b25a7` (origin/main). The diff is backend, openspec and the api-contract skill only. There is no `frontend/` change, so step 4 (UI) does not apply and no servers were started.

### What I verified (with evidence)

**The merge since the evaluator's PASS.** `49162a284..d4806fd1d` brings in HEL-2218 only. Its backend files are all BigQuery and RestPaged connector files. `comm` of its changed backend files against this lane's changed backend files is empty, so the merge does not overlap this change.

**Lane specs, fresh at HEAD.** I ran this myself (nice 19, -Xmx3g, lane DB):

```
sbt "testOnly *SameHash* com.helio.domain.engine.RequestNameLimitsSpec *AnalyzeWithAiDuplicateOrderSpec"
```

- Result: exit 0, `Tests: succeeded 130, failed 0`.
- Raw output: `.concertino/scratch/HEL-2221/skeptic-final-lane-specs.txt` (main checkout).
- Best-of-3 CPU per probe, against the 600 ms budget:

| Probe | Best of 3 |
| -- | -- |
| analyze-proposal | 90 ms |
| rename keys | 60 ms |
| rename targets | 50 ms |
| pipeline create | 30 ms |
| stored GET | 30 ms |
| headers | 130 ms |
| parameters | 120 ms |
| static | 60 ms |
| schema edit | 110 ms |
| preview config | 90 ms |
| preview row | 90 ms |
| draft save | 270 ms (worst single run 570 ms) |

**Existing specs for the touched areas, fresh at HEAD.** I ran FormPanelSpec, AnalyzeWithAiConfigSpec, CastStepSpec, ProposalRestApiConfigSpec, RestApiConfigPayloadToDomainSpec, RestApiConfigSpec, DatasetSchemaMigrationSpec, OutputConfigValidationSpec, PipelineShapeService/RoutesSpec, FormPanelRoundTripSpec, DraftDiffSpec, DraftDiffFilterSpec, and the `*RenameStep*`, `*FillNull*`, `*LookupStep*`, `*DraftSave*Spec` and `*StepWrite*Spec` globs.

- Result: exit 0, `succeeded 565, failed 0`, hel1468-guard `failed=0 aborted=0`.
- Raw output: `.concertino/scratch/HEL-2221/skeptic-final-existing-specs.txt`.
- The evaluator's full 8-shard suite (14,552 passed) was run at 49162a284. The only change since is the disjoint merge above.

**Red first.** These commits come before their fixes:

| Red commit | Red output | Fix commit |
| -- | -- | -- |
| `4c97627a5` | `red-run.txt`, 13 of 14 failed | `faa0146bd` |
| `8f307f37d` | `red-run-cycle2.txt`, 5 of 15 failed | `1bdba96b4` |
| `42a23a020` | `red-run-s3.txt`, 3 of 9 failed | `27fe30d7d` |

All three are raw sbt output, with MEASURED lines of 4580, 3030, 1760, 2810, 1730 and 5470 ms on the unfixed code.

The fix commit `faa0146bd` later replaced `red-run.txt` with a re-run on an unmodified-main detached worktree that had the final specs copied in. The re-run's paths show this: `scratch/HEL-2221/main-wt`. measurements.md discloses it, and the original red output stays in `4c97627a5`. This is acceptable, but noted.

**AC1 (site list and approach).** This is met by design.md D1-D7 and `enumeration.md`. I re-checked the request `Map[String, ...]` fields in `api/protocols`. The only remaining `Map[String, String]` request fields are REST `headers`/`parameters`, in `SourceConfigPayloads` and `PipelineProposalProtocol`. Both get `NameKeyedMapFormat` (through `DataSourceProtocol`). `UserPreferences.zoomLevels` is keyed by stored dashboard ids and is never written from a request body. No `convertTo[Map[String, ...]]` is left in `src/main`.

**AC2 (refusal shape and status, no name).**
- Every refusal returns the single `RequestNameLimits.Message` (RequestNameLimits.scala:18-19). It holds no name and does not start with `HeaderSameHashPrefix`.
- Statuses I read in the code:
  - 422 through `rawConfigProblem` (PipelineStep.scala:330-333; the ClientWrite policy, PipelineCreatePreflight:164, ProposalStructureOps:164, PipelineStepWrites:168).
  - 422 for shape expand (PipelineShapeService:57).
  - 400 elsewhere: SourceConfigPayloads `build`/`validateTuning`, DataSourceService.validateStatic, DataSourceRowReadOps, DataSourceCsvTextCreateOps, SourceService.validateRestCreate, OutputConfigValidation.validate, FormPanel, PanelService.submitForm, PanelRoutes multipart, PipelineCreatePreflight client ids, ProposalClientIds, DraftCallerNames, DraftPreviewStepDecoder and DraftPreviewRequestDecoder.
- The specs assert the status, the `hash code` marker, and the absence of every one of the 9 names (for example `StepSameHashRoutesSpec.refused`).

**AC3 (red then measured green).** See the table above and measurements.md.

**AC4 (ordinary requests unchanged; 8/9 boundary).**
- The 8/9 boundaries are pinned per family. For example, `StepSameHashRoutesSpec` asserts `Created` for 8 and 422 for 9.
- `readStringMap`'s ordinary branch is `fields.map { case (k, v) => k -> str(v) }`. That is the same construction, on the same static type, as spray's `mapFormat.read`, with the same error text.
- `StepCodecUtil.stringMap`'s ordinary branch is the same `o.fields.map(entry)` as before.
- `writeStringMap` changes output only for a `SortedMap`.
- `DistinctNames.repeatedInOrder` keeps AnalyzeWithAi's first-repeat order, pinned red-first by `AnalyzeWithAiDuplicateOrderSpec`.
- **However, the one spec that is meant to pin "TreeMap only when tooManySameHash" for rename order is vacuous.** See CR1.

**AC5.** The helio-api-contract SKILL.md has one added line listing the statuses per family. No schema in `schemas/` documents these error bodies.

**AC6.** There is no file under `db/migration` in the diff.

**C1 (stored reads never refuse).**
- `StepConfigWritePolicy.RestorePriorStored` calls `validateRawConfig` only (StepConfigWritePolicy.scala:20).
- PipelineStepWriteChecks:157 downgrades an unchanged stored config to RestorePriorStored.
- DraftCallerNames skips the check when `allowExplicitIds` is set (undo).
- Decoders branch to a TreeMap and never refuse. The stored 16,000-key GET runs in 30 ms, and the original step survives a refused duplicate.

**S1, S2 and S3 are closed.**
- **S1.** `DraftCallerNames.names` counts every id raw and trimmed, and includes `roots[].sourceId`. It is pinned by the "only once trimmed" test, which is red in `red-run-cycle2.txt`.
- **S2.** `frameKeysProblem` unions all row keys across roots, lanes and sources in a `java.util.HashSet` (a bin with one String hash code treeifies) before `structure`. It is red in `red-run-cycle2.txt`.
- **S3.** `ProposalClientIds.checkAnalyze` runs first in `analyzeProposal`. It checks the client ids, then one union of the static columns and the step-config names and leaves. It is red in `red-run-s3.txt`. Validate and apply reach `validateStatic`/`rawConfigProblem`/`paginationProblem`.

**File length.** No file this PR creates or grows is over about 400 lines: `FormPanel.scala` is 397 (base 389), `DraftDiff.scala` is 389 (base 396), and every other changed file is under 380.

**CPU probe flake risk.** The risk is acceptable:
- Suites run sequentially inside each forked JVM (`Test / testForkedParallel := false`, build.sbt:114), so process CPU is not shared with a concurrent suite.
- The minimum of 3 runs drops JIT and GC noise.
- The worst best-of-3 is about 2.2x under budget (draft save, 270 ms).
- The unfixed code and the recorded mutations cost 900 ms or more.

### Verdict: REFUTE

### Change Requests

1. **The rename order regression spec cannot fail under the mutation it guards against.** The spec is `StepSameHashRoutesSpec.scala:100-109`, "fold a chain and a swap over five or more ordinary entries exactly as before" (design D8; spec scenario "Ordinary rename order is unchanged"; Standing Constraint C1's "ordinary decodes keep today's map construction").

   It folds the entries `a->b, b->c, x->y, y->x, m->n, q->r`. I measured the Scala 2.13.18 immutable `HashMap` iteration order of those keys: `x y a m q b` (javac/java probe against scala-library 2.13.18). Sorted (TreeMap) order is `a b m q x y`. In both orders `a` comes before `b` and `x` before `y`, so every chain and swap applies in the same relative order. Folding the test row both ways gives the identical result: `{c=1, n=5, r=6, x=3, z=7}` for both (a Java fold probe).

   So a mutation that always builds a `TreeMap` would pass this spec. That mutation would be `StepCodecUtil.stringMap` and/or `RequestNameLimits.readStringMap` returning `TreeMap.from(...)` unconditionally. Such a mutation silently changes how real chained renames resolve, which is exactly what C1 forbids. No mutation in mutations.md covers the always-TreeMap direction: M2 and M3 only disable the branch.

   Required change:
   - Pick rename entries whose HashMap iteration order inverts at least one chain relative to sorted order, so the rows differ between the two orders. Assert the concrete expected row, not only a re-computation through `entries.toMap`.
   - Apply the always-TreeMap mutation to `StepCodecUtil.stringMap` and to `RequestNameLimits.readStringMap` (each on its own), show the spec goes red, revert, and record it in mutations.md with the raw run.
   - If `readStringMap` is not reached by this spec (`RenameConfig.decode` uses `StepCodecUtil.stringMap`; `RenameConfig.format`/`ColumnSchemaInference` use `readStringMap`), add the same order assertion through a path that reaches it. For example, compare `RenameConfig.format.read` against the expected fold, or check the REST `headers` iteration order of a 5+ entry map that `RestRequestComposer` sends in map order.

   This is a test-only change. No production code needs to change: I read both ordinary branches and they are today's construction.

### Non-blocking notes

- **Parity.** Analyze-proposal checks ONE union across static columns and all step configs, while validate and apply check each config on its own. A crafted proposal can therefore be refused by analyze and accepted by apply (the evaluator's note). No ordinary proposal is affected. It would be worth one line in design.md D2 or the SKILL.md entry saying this is intended.
- **Red evidence.** `red-run.txt` at HEAD is a re-run (unmodified main with the final specs), not the file committed in `4c97627a5`. Both are raw runner output and the replacement is disclosed. A future cycle should keep the original file and add the re-run under a new name, rather than overwrite it.
- **Follow-up candidate (do not file here; the driver decides).** The evaluator raised same-hash column names piling up across steps (many steps of 8 each, so a row ends up with thousands of same-hash keys at run time). It is out of this ticket's scope:
  - The ticket's fix line is about the request-body decode sites.
  - The same accumulation is reachable through many separate single-step requests, which no per-request union can close. Only a per-pipeline or run-time bound (a row-key count or a same-hash check on the inferred schema) closes it.
  - Suggested label: security, Medium, Follow-up.
- **Scratchpad files.** The two order probes (`Probe.java`, `Fold.java`) were written to the session scratchpad (`/tmp/claude-1000/s/763503473032/scratchpad/hm/`), not the repo. No lane process was left running; I started no servers.
