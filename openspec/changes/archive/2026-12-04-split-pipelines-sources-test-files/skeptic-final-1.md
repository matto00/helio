## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed head: 2a5a22d616050b626b9a0a398d0482f500810b9c. Live review base: 1cb6090c421e7accbe2e692c56da0d83cb1fe464
(`resolve-review-base.sh`, exit 0; equals `origin/main` after a fresh fetch, and is the branch's merge-base, so the branch is current with main).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/split-pipelines-sources-test-files/HEL-1977`.
No UI change, so step 4 (UI review) does not apply.

### What I verified (with evidence)

**1. D5.5 CI JUnit comparison, base tree against the PR.** I ran my own parser over my own downloads of the four `backend-junit-reports-shard-N`
artifacts of each run. Only reports whose suite `timestamp` falls inside that shard job's own window were counted.
- Base run: 47365012535 is PR #1365's final run (head e8cf81eca, attempt 1, success). Its `backend/` tree (aa23551cb) is byte-identical to the
  `backend/` tree of the live base 1cb6090c4 (`git rev-parse <sha>:backend`).
- PR run 47403093842 (head 9676476ce, attempt 1): 3,720 report files, 990 fresh, 0 suites with two fresh reports, 11,758 testcases, all succeeded.
- Base run: 3,651 files, 969 fresh suites, 11,766 testcases, all succeeded, but ONE suite has two in-window reports. That suite is
  `DraftPreviewHeapSpec` (8 tests):
  - The real one is in shard 0, timestamp 15:36:33.
  - Shards 1, 2 and 3 each hold a byte-identical (`cmp`) cache-restored copy stamped 15:29:29.
  - That stamp falls inside shard 3's own window (job start 15:29:25), so the timestamp rule alone cannot reject it.
  - It is a cache artifact of the base run, not part of the diff. With the duplicate removed the base has 11,758 testcases.
- Result: the full-name multisets are equal. The only base-side excess is exactly those 8 duplicated DraftPreviewHeapSpec names. Nothing is
  only in the PR, and the (name, outcome) multisets differ only by those same 8 entries.
- Affected suites: 8 base suites with 502 tests, against 29 PR suites with 502 tests. Each of the 29 has exactly one fresh report, and the
  per-suite counts equal `evidence/redistribution-table.txt`.
- Final head: run 47408538037 (head 2a5a22d61, the weights push, attempt 1) finished all four backend jobs green. Its fresh reports hold
  990 suites and 11,758 testcases, all succeeded, and the name and (name, outcome) multisets are identical to run 47403093842.

**2. Verbatim / no helper duplication (independent of the evaluator's tokenizer).**
- I concatenated the eight originals at base (10,755 lines) and every changed file under `api/routes/{pipelines,sources}` at HEAD.
- I normalised the lines: trimmed, dropped blanks, imports, package, class/extends/with headers, scaladoc and brace-only lines, and stripped
  the `private`/`protected[...]` prefixes.
- The sorted line multisets differ only in the following:
  - before only: one `// Tests` comment
  - after only: the 14 repeated subject headers (`"PipelineStepRoutes" should {` x5, `"PipelineRun routes (composed)" should {` x2 and
    7 others, as D1 requires) and the 9 support-trait headers
- Every helper, seeder, stub and lifecycle line appears exactly as often as before, so no helper was copied.
- Direct counts are equal: `cleanDb()` 126/126, `cleanAll()` 16/16, `cleanPipelines()` 26/26, `" in {"` 493/493.

**3. DB-state independence (C4 record).** I read `evidence/c4-fresh-db-record.txt` and spot-checked the risky reads at HEAD:
- Every `Get("/api/data-sources")` list read in a non-first class follows a leading `cleanDb()`, or finds only the test's own id:
  - `DataSourceRoutesImageRefreshDeleteSpec`: line 293's `items shouldBe empty` test begins with `cleanDb()`, and line 348 is a `contain(sourceId)` read
  - `DataSourceRoutesRowsSchemaSpec`: line 253, same pattern
- The whole-table `dataSourceCount()`/`pipelineCount()` helpers are used only by a test that begins with `cleanAll()`.
- `PipelineRunRoutesPersistenceSpec:199`'s count is scoped by `pipeline_id`.
- `PipelineStepRoutesSupport.seedPipeline` uses a fresh `UUID.randomUUID()`, and each support trait's `beforeAll` seeds the users.
- The record's claims hold where I checked. Three runs (two CI, plus the executor's local run) show identical outcomes.

**4. Weights rows.**
- I recomputed all 29 rows as `JUnit time + max(1.0, setup)`. The JUnit times come from my own artifact parse (they equal
  `ci-weights-refresh.txt`) and the setup terms from `per-class-setup-times.txt`.
- All 29 equal the committed `test-suite-weights.tsv`: 0 mismatches, no duplicate suite rows.
- The tsv diff against base removes only the eight original rows (three names re-priced) and adds the new suites.

**5. CI leg times ("Compile and test" step, `gh api .../jobs`).**
- Run 47403093842 (9676476ce): 364 / 425 / 364 / 537 s. These match `evidence/ci-leg-times.txt`.
- **Final head run 47408538037 (2a5a22d61): 551 / 442 / 525 / 496 s** (legs 0/1/2/3). All are at or under the 560 s signal, but leg 0 has
  only 9 s of headroom.
- For comparison, the 4e base run 47365012535 legs were 503 / 456 / 350 / 486 s.
- The same test set (identical names) totalled 1,690 s on one run and 2,014 s on the next. So runner variance (about 20%) dominates, and the
  acceptance signal is met on both runs. This is HEL-1936's territory (no hand re-partitioning).
- The rest of run 47408538037 (e2e etc.) was still in progress when I wrote this: 7 jobs succeeded, 9 in progress, 0 failed.

**6. Line counts / wave-4 parent close.**
- At HEAD, `git ls-files 'backend/src/test/**.scala'` (1,157 files) has 0 files over 400. I cross-checked this with a plain `grep '\.scala$'`
  listing.
- `evidence/over-400-final.txt` has an empty body. The largest changed source file is 393 lines.
- The PR can carry "Closes HEL-1948".

**7. Name-pinned references.**
- Every edit outside the split files is a comment-only pointer change (`git diff -U0`, all 13 hunks read):
  - two main-code scaladocs
  - `openspec/specs/pipeline-preview-api/spec.md:54`
  - ten test comments
- I confirmed each pointer's target exists:
  - `seedDsImage`, `seedPipelineWithDtId` and `makeRoutes` are in `PipelineRunRoutesSupport`
  - "created AFTER its node already ran" is in `OutputRoutesRowsSortSpec`
  - the multi-root/preview tests are in `OutputRoutesOpsListPreviewSpec`
  - the cast rejection test is in `PipelineAnalyzeRoutesValidatorsSpec:222`
  - the six cross-user tests: five are in `PipelineStepRoutesJoinUnionLookupSpec`, and one (lookup PATCH) is at `PipelineStepRoutesReorderSpec:43`
- No Flyway, workflow, script or frontend file is touched.

**8. Guards.**
- `npm run check:scala-quality` (exit 0): "clean (375 soft warning(s))".
- `npm run check:test-temp-dir-hygiene` (exit 0): clean.
- `RouteTestBaseGuardSpec`, `EmbeddedPostgresStartGuardSpec`, the summary guard and the rest of the backend suite ran green in both CI runs
  (all 11,758 succeeded).

**9. Lane constraints.**
- The parent cleanup epic's id appears 0 times in the commit messages since base, in the `+` lines of the diff, and in the PR title/body.
- The PR title is as mandated.
- The PR is a draft and its body is still the D8 placeholder ("re-derived from the final head before it leaves draft").

### Verdict: CONFIRM

All ACs trace to evidence:
- before/after line counts: `line-counts-*.txt`, and my own re-measure
- every name kept and the count not dropped: my CI JUnit multisets, base equal to PR equal to final head
- weights updated and balanced with headroom: recomputed, and legs at or under 560 s
- helpers shared, not copied: line multiset
- every file at or under 400: 0 over
- the conditional parent close: over-400 is empty

The change is structure-only: no production code changed, and assertions are identical.

### Non-blocking notes
- **Delivery must use the final-head numbers (task 4.3 / D8).**
  - The PR body and `evidence/ci-leg-times.txt` must report run 47408538037's legs (551 / 442 / 525 / 496 s, leg 0 9 s under the 560 s
    signal), not the 9676476ce run's 364 / 425 / 364 / 537 s.
  - The HEL-1936 note should say that the same test set varied 1,690 to 2,014 s across two consecutive runs.
  - The final body must say "Closes HEL-1977" and "Closes HEL-1948".
  - `evaluation-2.md` is still untracked.
- **`test-suite-weights.tsv` line 7** (the first-pass comment, "refreshed from the PR's CI run at delivery") describes values that no longer
  exist in the file. The 4a-4e precedent left only refresh comments: `git log -S 'count share'` finds this commit as the first ever. It is
  acceptable: it is a comment only, no tool reads it, and line 8 supersedes it. Dropping it in any later commit is a nicety, and it is not
  worth a CI cycle on its own. Line 8 also lacks the trailing period its siblings have.
- **D5.5 method caveat for future waves.** The per-shard window rule did not by itself reject a cache-restored report on the base run,
  because its stamp fell inside shard 3's window. A byte-identical-copy-across-shards check (or the shard's own suite assignment) closes that
  gap.
- **Follow-up triage candidates** (pre-existing, moved verbatim per C7; already listed by the evaluator, and I confirm them):
  - the stale `testOnly *OutputRoutesSpec -- -z "task 7.1"` example now in `OutputRoutesSortFilterSpec.scala:267`
  - the "triad" comment that `PipelineCapabilitiesRoutesSpec.scala:42/45/52` cites but no OutputRoutes file contains
  - the inline `java.awt` FQN at `PipelineRunRoutesSupport.scala:147`
  - also: `PipelineStepRoutesReorderSpec` holds the lookup-PATCH ACL test and the aggregate/splittext op-acceptance tests besides reorder,
    so its name is looser than its content (cosmetic)
- Scratch: my artifact download dirs and line-multiset dir were deleted after the counts were recorded. The comparison script remains at
  `/home/matt/Development/helio/.concertino/scratch/HEL-1977/skeptic-junit-compare.py`.
