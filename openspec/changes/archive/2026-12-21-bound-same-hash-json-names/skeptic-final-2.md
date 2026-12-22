## Skeptic Report — final gate (round 2, skeptic-final-2.md)

I reviewed HEAD `f8c3af1a92eba45feee41b419262c4a7f7a9c721` against the live base `44cef5165f3e2f9c3da2872630b87eeae40e32c2`, which `resolve-review-base.sh` returned for origin/main. The change is backend only, so the design step does not apply. This round re-reviews the PR after two merges from main: HEL-2220 (`497b1431c`) and HEL-514 (`44cef5165`).

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` answered `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/same-hash-json-names/hel-2212`.

**The code under review is byte-identical to what round 1 confirmed.**
- `7da51b37a` (round 1's SHA) is not an ancestor of HEAD, because the branch was squashed into `406f05da7` and `418642709` afterwards. So I compared the patches directly instead of relying on history.
- I diffed `git diff d8260a947 7da51b37a -- backend .claude/skills` (round 1's base to round 1's head) against `git diff 44cef5165 HEAD -- backend .claude/skills` (today's base to HEAD), with `index` lines removed. The two were **identical**, hunk headers included.
- `git diff --stat 7da51b37a 406f05da7 -- . ':!openspec'` is empty.
- Since the squash, the branch's own commits add only openspec files: the archive move and `auditor-report.md`.

**Neither merge undid or contradicted anything.**
- `git show --remerge-diff` on both merges (`f8c3af1a9` and `1b17777c5`) prints no conflict resolution.
- HEL-2220 changes only a frontend audit allowlist. It touches no file in this PR.
- `.claude/skills/helio-api-contract/SKILL.md`: a word diff against the base shows exactly one change. It is this PR's HEL-2212 clause at the end of the limits entry. HEL-514's entries are intact.
- `backend/src/main/scala/com/helio/domain/connectors/README.md`: the diff against the base is exactly the five-line "Same-hash names (HEL-2212)" bullet, after HEL-2211's BigQuery paragraph. HEL-514's rewritten "Brand-aware create sites" section and Sheets worked example are untouched, and nothing in them contradicts the bullet.

**HEL-514 adds no path that turns names a sender chose into rows.**
- I read every `backend/src/main` line HEL-514 changed. They cover:
  - an `oauthProvider` field on `ConnectorBrand`/`ConnectorBrandResponse`
  - the `google_sheets` registry entry
  - the validation for `ConnectorBrandRules`
  - `ConnectorAuthShape.brand`
  - the brand checks in `ConnectorEntityService`
  - the OAuth redirect path `/home`

  None of these reads, parses or flattens source data.
- A Sheets source is a `rest_api` connector. Its replies go through the REST driver. A plain JSON reply reaches `JsonFlattener.detectMapPaths`, which is this PR's check. The `header_row` shape goes through `RestRowShape`, where HEL-2203 already checks `SourceReadLimits.tooManySameHash`. design.md lists that path as covered by HEL-2203 (the "REST header rows" row).
- HEL-514 did not touch `RestRowShape`, `JsonFlattener`, `SourceReadLimits` or `RestApiConnectorDriver`. `RestApiConnectorDriver.scala` is still exactly 400 lines.
- Brand ids come from the fixed registry, not from a source.

**The acceptance criteria still hold on the real paths.**
- The code is unchanged, so round 1's trace of each criterion still applies. That trace covered the refusal in `detectMapPaths`, SQL, CSV, dataset and `CsvObjectRows`, the linear ConvertFormat, the path list in design D8, the 30-second answer in measurements.md/D9, the unchanged-output specs, and the red runs.
- I re-checked that the criteria still hold at HEAD with this run:
  - **Command:** `DATABASE_URL=<lane DB> DB_USER=$USER nice -n 19 sbt -J-Xmx3g "testOnly ..."`, run from this worktree's `backend/`. The sbt project line names this worktree.
  - **Suites:**
    - this PR's specs: SameHashFlattening, SameHashUnchanged, SameBucketWork, CsvDatasetSameHash, ClassifyWork, SqlRowReaderSameHash, ConvertFormatSameHashUnchanged, SameHashPreviewRoutes, CsvSameHashRoutes, DataSourceServiceCsvSameHash and NewDatasetColumnOrder
    - the existing specs they protect: FlattenedNameUnchanged, JsonFlattener and SourceReadLimitsSameHash
    - the specs where HEL-514 meets this change: RestRowShape Boundary, Corners, Limits and RowLimit; GoogleSheetsConnectorRoutes; ConnectorBrandRoutes; ConnectorAuthShape
  - **Result:** exit 0, `Tests: succeeded 163, failed 0, canceled 0`, 21 suites. The raw output is in `/home/matt/Development/helio/.concertino/scratch/HEL-2212/skeptic-final-2-specs.txt`.
- evaluation-4.md says it ran a wider set at the same SHA: 1449 succeeded, 0 failed. My run agrees with it on every suite we both ran.

**Worktree state.** `git status --short` shows only the untracked `evaluation-4.md` (the evaluator's) and this report. I started no servers and left no processes running.

### Verdict: CONFIRM

### Non-blocking notes
- Round 1's notes still stand:
  - D9 ("the 30-second limits do not cover this work") must be posted on the ticket at delivery.
  - The reported findings for follow-up triage remain: Helio's own request bodies turned into `Map[String, String]`, and cell values in group-by, pivot and join.
- The full suite has not been run locally at HEAD. CI will be its first full run, but the merges add no backend code that this change interacts with.
