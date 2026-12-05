## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `1c7978f3a0484ee5342b43303c423a95c7d01e6a` against the live-resolved base `1c0faea99256b358fc9abff0b34faad441dd9b58`
(`resolve-review-base.sh`). origin/main (`f1c6e869a`) has not changed any file under `services/sources/` or
`docs/live-draft-preview.md` since the base, so no re-split is needed yet. Task 4.x (merge from main) is intentionally open.

### Phase 1: Spec Review — FAIL

- AC1 (line counts): PASS. Checked with `wc -l`: ContentSourceSupport 288, SourceService 324, DataSourceService 307. The largest
  new file is DataSourceRefreshOps at 302. Every file is at or under 400, and under the design's 360 aim.
- AC2 (structure only): PASS. Verified independently (see Phase 2).
- AC3 (call sites unchanged): PASS. `git diff --stat 1c0faea99 HEAD -- backend/src/test frontend e2e schemas scripts .github` is
  empty. A whole-build class comparison I ran myself (both trees compiled fresh in detached scratch worktrees) found that every class
  outside the `services/sources` split groups is byte-identical. Base has 4660 class files and after has 4670. Every differing,
  added or removed class file is in the ContentSourceSupport, SourceService, DataSourceService, EgressCheck or Row* group.
- AC4 (proof): PASS. See Phase 2 for the gates I re-ran.
- AC5 (defects become follow-ups): no inline fixes in the diff.
- AC6 (PR closing keywords): not yet applicable (pre-PR).
- C8 / RestSourceConstructionSiteSpec pin: `createRestWithConfig` (SourceService.scala:293) and its `RestSource(` line (:295) stay in
  SourceService.scala, and the spec passes in my run.
- Constraints C1-C8: honoured, except C6 and C7, which belong to the still-open task 4.x.
- Issue (D6 pointer accuracy): docs/live-draft-preview.md:57 was rewritten to cite
  `` `DataSourcePreviewOps.scala:30`, `previewStatic` `` for the claim that "`GET /api/data-sources/:id/preview` is clamped to 500 and
  supports only csv/dataset". `previewStatic` (line 30) does neither of those things. The clamp
  (`math.max(1, math.min(500, limit))`) and the csv/dataset-only dispatch are in `preview` at DataSourcePreviewOps.scala:14-26. The base
  pointer (1349-1358) was already stale and landed on previewStatic's body. This PR re-anchored it faithfully but now *names* the wrong
  member, which is the one thing D6 asked the new pointers to get right. The other two rewritten pointers are correct:
  `DataSourceService.scala:77,300` with `staticMaxRows`/`DatasetMaxRows`, and `SourceRefreshPreviewOps.scala:80,93` with
  previewSql/previewRest.

### Phase 2: Code Review — PASS

Fresh evidence (my own runs, not the executor's report):
- **Member-verbatim (independent of the executor's checker).** I normalised `private[sources] ` to `private ` and compared the line
  multiset of the three base files with that of the 15 after files. Ignoring imports, package lines, blank lines and lone `}`, the only
  differences are the three owner headers, the constructor parameters turned into `private[sources] val`, and the 10 trait headers.
  Each is a `private[sources] trait X { self: Owner => `. I also split every new file's body into blank-separated chunks, and every
  chunk is a contiguous substring of the base text (0 non-contiguous chunks in all 12 files).
- **Executor's `check_split.py` re-run on the lane:** exit 0, "RESULT: clean". 248/248 string literals. All Future, recover, map,
  flatMap, implicit, getLogger, log., sys.env and system counts are equal. getLogger appears once per owner and never in a trait.
- **Bytecode:** I compiled base and HEAD in detached worktrees under scratch. Both were sbt 2 disk-cache hits, which are content-keyed,
  and both worktrees have been removed. Re-running `bytecode_compare.py` gave signatures "every base method present" and references
  TOTAL UNEXPLAINED 0 (raw 317). This matches the committed `bytecode-compare.txt`. In addition, `javap -c -p -constants` of all 18
  EgressCheck*/Row* class files is identical base vs after, apart from the `Compiled from` line.
- **Targeted sbt** (lane DB helio_hel1985, `-J-Xmx3g`, `nice -n 19`): `testOnly com.helio.services.sources.*
  com.helio.api.routes.sources.DataSourceDeleteAutoConnectorRoutesSpec` ran 44 suites, 464 succeeded, 0 failed, 3 canceled (the
  HELIO_MEASURE report-only tests). This includes RestSourceConstructionSiteSpec, DataSourceDeleteAutoConnectorSpec (logger identity)
  and ContentSourceSupportSpec. I did not re-run the full 8-shard testFull.
- **Full-suite before/after:** I recounted the JUnit XML of all 16 executor shard runs in scratch myself. The (classname, name,
  outcome) multisets are equal: 11825 = 11825, all passed in the XML.
- **Gates:** `check:scala-quality` exit 0 (379 soft warnings), `check:schemas` exit 0, `check:openspec` exit 0, `format:check` exit 0.
- **e2e smoke:** I ran it myself. Servers were started via start-servers.sh with the lane DB and stopped via stop-servers.sh. I ran
  hel1079, hel1080, hel1907 and hel1628 with 2 workers: 13 passed (59.6 s), and the throwaway users were cleaned up.

Judgement on the executor-reported deviations:
1. **Wildcard imports dropped in EgressCheck.scala and DataSourceRowResults.scala:** acceptable. D1's never-prune clause is qualified
   with "from a file whose moved text could use them". These two files hold only data types, and no duration or SourceConfigParsing
   member can be reached from them. The exception is recorded in modifier-changes.txt and enforced as a closed list in check_split.py.
   The decisive evidence is that both files' class files are bytecode-identical to base (javap check above).
2. **Test lists committed as sha256 digests plus per-shard counts:** acceptable. Equality is real: I re-derived it from the XML. The
   digest recipe is not stated, though. It is sha256 of the list *without* a trailing newline, so `sha256sum names.txt` gives a
   different value. See the suggestion below.
3. **Scripts committed as .txt with two helpers summarised:** acceptable. check_split.py, bytecode_compare.py, classdiff.py and
   run_shard.sh are verbatim in check-scripts.txt. gen_split.py and scalamembers.py are in split-generators.txt, differing from scratch
   only in stripped comment lines. summarize.py (53 lines) and red_runs.sh (37 lines) are prose-summarised. See the suggestion below.
4. **Soft warnings 379 vs 378:** confirmed by running the checker in the base worktree (378). The three over-250 base files are
   replaced by four over-250 files: ContentSourceSupport 289, DataSourceRefreshOps 303, DataSourceService 308 and SourceService 325.
   That warning is informational per CONTRIBUTING.md:236. The ~400 limit binds, and it is met.

Other checklist items:
- Canonical code quality: no inline FQNs (checker clean).
- Widenings: only to `private[sources]`, each listed with its referencing file.
- Traits hold only defs.
- Init order: every val stays in the owner body, in its original order.
- No dead code and no over-engineering: the traits mirror the 5a/5b precedent.

### Phase 3: UI Review — N/A

No changed file matches `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`. The sources e2e smoke was still re-run
as AC proof (Phase 2).

### Overall: FAIL

### Change Requests
1. docs/live-draft-preview.md:57: replace `` (`DataSourcePreviewOps.scala:30`, `previewStatic`, mixed into `DataSourceService`) `` with a
   pointer to the member that actually clamps and restricts kinds, e.g.
   `` (`DataSourcePreviewOps.scala:14-26`, `preview`, mixed into `DataSourceService`) ``. Update the matching line in
   evidence/pointers-updated.txt.

### Non-blocking Suggestions
- tests-before.txt / tests-after.txt: state the digest recipe, i.e. sha256 of the sorted lines joined by `\n` with no trailing
  newline, as summarize.py computes it. Otherwise a reader running `sha256sum` on the lists gets a different value
  (800f0a8f... vs the recorded 4c1ee930...).
- check-scripts.txt / checker-red-runs.txt: commit summarize.py and red_runs.sh verbatim. They are 90 lines together, and committing
  them makes the digests and the red runs reproducible from the evidence alone.
- When task 4.1 merges main, re-run check_split.py and bytecode_compare.py as C6 requires, even though main has not touched these files
  so far.
