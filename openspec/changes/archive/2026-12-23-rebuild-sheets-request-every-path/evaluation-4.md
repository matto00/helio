## Evaluation Report — Cycle 4 (evaluation-4.md)

This review covers HEAD `529fa4fc945f54508de17d81cfa9c3be8b4fbe30`, which merges `origin/main` `44937da21` (HEL-2221) into the branch at `6f0432ed5`. The diff base was resolved live with `resolve-review-base.sh`: `44937da21425cb58ff242a69e5c07d8a536ac31f`.

The last head I passed was `975f27284` (evaluation-3). Since then the branch has three commits:
1. The squash `8d54222fe`.
2. The archive commit `6f0432ed5`.
3. The merge `529fa4fc9`.

### Delivery commits and the merge

- **Squash `8d54222fe`:** `git diff 975f27284 8d54222fe` adds only `evaluation-3.md` and `skeptic-final-1.md`. No code changed.
- **Archive `6f0432ed5`:** it moves the change dir to `archive/2026-12-23-rebuild-sheets-request-every-path/` and drops `files-modified.md`. It also applies the three spec deltas to `openspec/specs/{google-sheets-source,google-sheets-feature-flag,source-config-edit}/spec.md`. `openspec validate --specs --strict` passes: 625 passed, 0 failed.
- **The PR's own diff is unchanged by the merge.** `git diff --stat 44937da21...HEAD` is 62 files, +9019/-118, exactly the same as the pre-merge branch diff `c7a0af5c9..6f0432ed5`.
- **`.claude/skills/helio-api-contract/SKILL.md` (resolved by hand):** the resolution is a clean union.
  - The added HEL-2221 "Same-hash request names" bullet is byte-identical to main's line, from `git diff 6f0432ed5 529fa4fc9`.
  - The HEL-2227 sentence in the Google Sheets bullet is byte-identical to the branch's line, from `git diff 44937da21 529fa4fc9`.
  - There are no conflict markers.
- **`PipelineProposalAnalyze.scala` (auto-merged):** both sides' changes are present.
  - Main's change is HEL-2221 `ProposalClientIds.checkAnalyze` at the top of `analyzeProposal`. So the client-id check runs before any inline root's Sheets derivation.
  - This change's contribution is the `RestApiConfig` import and the derive-before-`inferSchema` block, byte-identical in `git diff 44937da21 529fa4fc9`.
  - The file is 369 lines.
- **`SourceService.scala` (auto-merged):** both sides' changes are present.
  - Main's change is the `RequestNameLimits` guard first in `validateRestCreate`, plus the `{RequestNameLimits, SchemaField}` import.
  - This change's contribution is the `sheetsDerivation` value, the `configEdit` wiring, `derive` replacing `normalizeForConnector`, and the removal of the now-unused imports. These are byte-identical in `git diff 44937da21 529fa4fc9`.
  - Order on create is name limits, then kind and auth checks, then the connector checks, then the flag, then the derivation. HEL-2221's refusal runs before any lookup.
  - The file is 341 lines.

### Phase 1: Spec Review — PASS

Scope, tasks and AC coverage are unchanged from cycles 1 to 3. The archived specs reflect the implemented behaviour, and validation passes.

### Phase 2: Code Review — PASS

I re-ran these gates fresh on `529fa4fc9` in `WORKTREE_PATH`. Outputs are in `.concertino/scratch/HEL-2227/eval1/`, in the `*-c4*` files.

| Gate | Result |
| --- | --- |
| `format:check` | 0 |
| `typecheck` | 0 |
| `check:scala-quality` | clean |
| eslint on the PR's changed `.ts`/`.tsx` files | 0 |
| File length | no PR file over 400 lines |
| `com.helio.services.sources.*` | 70 suites, 688 passed, 0 failed |
| `com.helio.services.pipelines.*` | 137 suites, 990 passed, 0 failed (includes HEL-2221's `ProposalClientIds` paths and `SheetsRootWritePathsGuardSpec`) |
| `api.routes.{sources,googlesheets,proposals,patchsets,assistant,panels}.*` + `api.protocols.*` + `RequestNameLimitsSpec` | 156 suites, 1413 passed, **1 failed** (see below) |

The backend shards ran with `nice -n 19 sbt -J-Xmx3g` and `HELIO_TEST_JVM_XMX=2g`.

**The one failure is already on main, not caused by this PR.**
- The failing test is `DataSourceRoutesRowsAppendSpec` "should apply display name overrides to the committed DataType", with `None was not equal to Some("Identifier")` at `DataSourceRoutesRowsAppendSpec.scala:79`.
- It is order-dependent:
  - It passes when the spec runs alone on this head (15/15).
  - It fails every time in a run of the whole `com.helio.api.routes.sources.*` package on this head (321 passed, 1 failed).
- **It fails identically on `origin/main` `44937da21` with no HEL-2227 code.** I ran the same package in a throwaway `git worktree add --detach` (since removed) and got the same failure, same message and same line: 321 passed, 1 failed. The output is in `sbt-c4-main-routes-sources.txt`.
- At cycle 1 (`1ee4826fb`, before HEL-2221) the same package was green in my run. The order-dependence therefore arrived with main's HEL-2221 (which adds `SourceSameHashRequestRoutesSpec` to this package), not with this change.
- It is not a finding against HEL-2227. It is reported to the orchestrator and driver as a main-branch problem.

**Frontend:** `git diff 975f27284 HEAD -- frontend e2e package.json` is empty, and HEL-2221 changed no frontend files. The frontend tree is therefore identical to the one where I ran full jest (1374/1374 suites, 13753 tests) and the build at cycle 3. `format:check` and typecheck were re-run above.

**Skipped hooks (CON-185):** this is a merge commit. The executor reports a hand-run of 53 suites and typecheck. My own gate run above covers the content.

### Phase 3: UI Review — PASS

No frontend or e2e file changed since cycle 3. The cycle-1 live UI review and the skeptic's cycle-3 e2e run on the merged tree still stand. I started no servers.

### Overall: PASS

### Non-blocking Suggestions
- **Main-branch item, for the driver (not this PR):**
  - `DataSourceRoutesRowsAppendSpec` "apply display name overrides" fails under package-order runs on `origin/main` `44937da21`, which carries HEL-2221.
  - CI may group it differently and pass. A `ci-sbt` failure on this PR's backend leg naming that test is this pre-existing main problem, not a HEL-2227 regression.
  - It needs its own ticket, which the driver should file.
- These carry over from earlier cycles, and both remain optional:
  - a test for the non-UUID branch of `lookup`;
  - a test for analyze failing closed when `sourceService` is null.
