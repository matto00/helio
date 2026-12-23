## Skeptic Report — final gate (round 2, skeptic-final-2.md)

This is a cold re-run on a new head. I reviewed HEAD `529fa4fc945f54508de17d81cfa9c3be8b4fbe30`, the merge of origin/main `44937da21` (HEL-2221)
into the archived branch. The diff base, resolved live by `resolve-review-base.sh` (exit 0), is `44937da21425cb58ff242a69e5c07d8a536ac31f`. My
outputs are in `/home/matt/Development/helio/.concertino/scratch/HEL-2227/skeptic-final2/`.

### What I verified (with evidence)

**The PR's own patch did not change in the merge.**
- I diffed `git diff c7a0af5c9 6f0432ed5` (pre-merge base to the archive commit) against `git diff 44937da21 529fa4fc9` (new base to HEAD),
  ignoring index and hunk-header lines. Only two context lines differ, and neither is a change line:
  - main's HEL-2221 SKILL.md bullet now appears as context;
  - the SourceService import line now reads `{RequestNameLimits, SchemaField}`.
- Both diffs are 62 files, +9019/-118.
- `git diff 975f27284 8d54222fe` adds only `evaluation-3.md` and `skeptic-final-1.md`.
- The frontend tree hash is identical at `975f27284` and `529fa4fc9` (`7172490033a4...`). `git diff 975f27284 529fa4fc9 -- frontend e2e
  package.json package-lock.json schemas` is empty.

**SourceService.scala (auto-merged).**
- `validateRestCreate` runs in this order:
  1. HEL-2221 `RequestNameLimits.problem` over the override names;
  2. the kind and auth checks;
  3. connectorId xor url;
  4. `SourceConfigValidation.rest`;
  5. `checkConnectorKind`;
  6. `checkConnectorPending`;
  7. `sheetsDerivation.derive`.

  So HEL-2221's refusal runs before any lookup, flag check or derivation.
- The removed `normalizeForConnector` is replaced by `SheetsRequestDerivation.derive`. It keeps the order lookup, then flag, then normalize. A
  non-Sheets or missing connector passes through unchanged, as before. `GoogleSheetsSourceConfig.normalize` returned non-Sheets configs
  unchanged anyway.

**PipelineProposalAnalyze.scala (auto-merged).**
- `analyzeProposal` starts with HEL-2221's `ProposalClientIds.checkAnalyze(proposal)` (line 54). The inline-connectorId root's
  `svc.sheetsDerivation.derive` runs later (line 327), before `inferSchema`, and fails closed when `sourceService` is null.
- Both sides' hunks are intact.

**SKILL.md (resolved by hand).**
- It is a union. The HEL-2227 sentence is inside the Google Sheets bullet. The HEL-2221 "Same-hash request names" bullet follows it
  unchanged: it appears only as context in the new-base diff, so the PR does not alter it.
- There are no conflict markers.

**Canonical specs.**
- `git diff 44937da21 529fa4fc9 -- openspec/specs/` touches only `google-sheets-feature-flag`, `google-sheets-source` and
  `source-config-edit`. Every removed line is re-added in the expanded `+` text, with one exception. The old "not re-derived in this change
  ... read-only pin still applies" sentence is deliberately superseded.
- No HEL-518 text, refresh requirement or HEL-2221 `request-name-limits` text is removed.
- `openspec validate --specs --strict`: 625 passed, 0 failed.

**Re-runs on HEAD.** All runs used `nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g` and the lane `DATABASE_URL` (`helio_hel2227`).

| Run | Suites | Tests | Output |
| --- | --- | --- | --- |
| `com.helio.services.sources.*` | 70 | 688 passed, 0 failed | `head-services-sources.txt` |
| `com.helio.services.pipelines.*` | 137 | 990 passed, 0 failed | `head-services-pipelines.txt` |
| `api.routes.googlesheets.*`, `api.routes.proposals.*` and named specs (below) | 46 | 270 passed, 0 failed | `head-routes-misc.txt` |

- The 3 canceled tests in the sources run are `DatasetWriteSubmitLatencySpec`'s report-only `HELIO_MEASURE` cases (2 canceled in the
  pipelines run).
- The sources run includes `SheetsConfigEditDerivationSpec`, `SheetsClientConfigDerivationSpec`, `PlainRestEditGuardSpec`,
  `SourceConfigEdit*`, `FeatureFlagSheetsRead/RunSpec` and `ConnectorAuthChangeCredentialSpec` (HEL-2228).
- The pipelines run includes `SheetsRootWritePathsGuardSpec`, `ProposalReadLimitStatusSpec` and HEL-2221's proposal client-id paths.
- The named specs in the third run are `ProposalSameHashRoutesSpec`, `RequestNameLimitsSpec`, `FeatureFlagSeamSpec`,
  `FeatureFlagSheetsRoutesSpec`, `SourceConfigEditRoutesSpec`, `ConnectorCredentialUseSpec` and `GoogleSheetsDriver*`.

**The evaluator's pre-existing-failure claim: verified.**

| Tree | Run of `com.helio.api.routes.sources.*` | Output |
| --- | --- | --- |
| HEAD `529fa4fc9` | 27 suites, 321 passed, 1 failed: `DataSourceRoutesRowsAppendSpec` "should apply display name overrides to the committed DataType" | `head-routes-sources.txt` |
| origin/main `44937da21`, no HEL-2227 code | the same failure, `None was not equal to Some("Identifier")` at `DataSourceRoutesRowsAppendSpec.scala:79`; 27 suites, 321/1 | `main-routes-sources.txt` |
| main before HEL-2221 (`c7a0af5c9`) | 26 suites, 315 passed, 0 failed | `pre2221-routes-sources.txt` |

- The main runs used a throwaway `git worktree add --detach` at those SHAs, which I have since removed.
- The pre-HEL-2221 tree has one suite fewer: HEL-2221 added `SourceSameHashRequestRoutesSpec`.
- So the order-dependence arrived with HEL-2221 and is not caused by this change. `SourceSameHashRequestRoutesSpec` itself passes on HEAD.

**AC trace.** It is unchanged from `skeptic-final-1.md`, and I re-checked it against the merged code:
- **AC1, one function:** `SheetsRequestDerivation` is the one function, reached from create, inline-root, dry run and apply through
  `validateRestCreate`, from the edit, from infer and test, and from analyze.
- **AC3, flag before derivation:** `derive` runs lookup, then `requireFlag`, and derives only on `Right(())`.
- **AC2 and AC5:** the derivation specs are green.
- **AC4:** HEL-2228 and HEL-2225 are green. The HEL-2225 frontend tree is identical to the one the round-1 skeptic ran jest and e2e on.
- No migration is added.

**UI.** The frontend and e2e trees are byte-identical to the round-1 CONFIRM's. I looked at the persisted captures again:
`/home/matt/Development/helio/.concertino/runs/HEL-2227/evidence/e2e-evidence/HEL-2227/sheets-edit-light.png` and `sheets-edit-dark.png`.
- The forms use the shared fields: Spreadsheet, Tab and Range, then READ LIMITS.
- No derived request controls are shown.
- The two themes are at parity.

I started no servers, because no UI code changed.

**Length and overlap.** No non-doc file in the PR is over 400 lines. HEL-2221's files overlap only in `SourceService.scala`,
`PipelineProposalAnalyze.scala` and `SKILL.md`, and all three merged cleanly as described.

### Verdict: CONFIRM

### Non-blocking notes
- **For the driver, a main-branch item:** `DataSourceRoutesRowsAppendSpec` "should apply display name overrides..." fails when the whole
  `com.helio.api.routes.sources.*` package runs on origin/main `44937da21`, and not on `c7a0af5c9`. It needs its own ticket. A CI failure
  naming it on this PR is not a HEL-2227 regression.
- These carry over from round 1:
  - the edit-form hint copy differs from the create form's;
  - the archived spec dropped the "read-only pin still applies to whatever is stored" sentence;
  - there are optional tests to add for the non-UUID `lookup` branch and for analyze with a null `sourceService`.
