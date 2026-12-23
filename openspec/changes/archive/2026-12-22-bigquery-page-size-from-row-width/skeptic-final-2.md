## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD: fe563c26aba88ef8c2819ca1db163aa5d5e2e65c. Base resolved live with `resolve-review-base.sh`: 8969f98fea5a28c3f74cb8ef3b98adf093f9a74e (origin/main, HEL-2216).
Backend-only change: no servers and no DB were started. PR #1564 head is the same SHA (`gh pr view 1564`).

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/bigquery-page-size-wide-rows/HEL-2218`.

**The merged head carries exactly the code skeptic-final-1 confirmed.**
- I diffed `git diff ed3de9e81 56c87fa3a -- backend` (the confirmed change against its old base) with `git diff 8969f98fe HEAD -- backend` (the current
  change against the live base), ignoring only `index` and `@@` lines. The two are identical. So the squash, the archive and the merge added nothing
  to and removed nothing from the backend change, README paragraph included.
- `BigQueryPageSize.scala` read in full at HEAD: the same rule (half the page limit over the running maximum bytes per row, seed `DefaultRowCap + 1`,
  64 B a cell in table mode, at least 1, at most `min(remaining, 10000)`). Nothing retries or splits a page.
- Limits unchanged: `git diff 8969f98fe HEAD -- backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala backend/src/main/resources`
  is empty.

**HEL-2216 does not interact with this change.**
- HEL-2216's backend files (`git diff --name-only ed3de9e81 8969f98fe -- backend`) touch feature flags, Sheets routes and services, auth and wiring.
  None are BigQuery files, `RestRequestIssuer` or `RestPagedFetch`.
- In `SourceReadLimits.scala` it adds only an import and `FeatureFlags.GoogleSheetsOffMessage` to `isLimitError`. No constant this change reads
  (`DefaultRowCap`, the page limit, `BigQueryReadBudgetBytes`, the message prefixes) moved.
- `SourceService` gains a `featureGate` parameter on the Sheets create path. It does not reach the BigQuery reader.
- `PageResponse.bodyBytes` is still read only by `BigQueryConnectorDriver.scala:173` (`git grep bodyBytes -- backend/src/main`). The other
  `PageResponse(` constructions are two-argument and take the default.
- README: both edits are in the merged file, in separate hunks (this change at about l.81-87, HEL-2216's at about l.186-187).

**Fresh gate run on fe563c26a (my own).**
`HELIO_TEST_JVM_XMX=2g nice -n 19 sbt -J-Xmx3g "testOnly com.helio.domain.connectors.BigQuery* com.helio.domain.connectors.RestRequestIssuer* com.helio.domain.connectors.RestPagedFetch* com.helio.services.sources.FeatureFlagSheetsReadSpec"`
gave exit 0, `Tests: succeeded 164, failed 0`, and `[hel1468-guard] ScalaTest summary: failed=0 aborted=0 unreadable=0`.
Raw output: `/home/matt/Development/helio/.concertino/runs/HEL-2218/evidence/.concertino/scratch/HEL-2218/skeptic-final-2-run.txt`.
- The PAGES lines are unchanged:
  - S8 query mode: 1001,4871 x 4,4516. Table mode: 1001,4882 x 4,4472.
  - S9 and W8 take 7 requests. T2 takes 41. T3 takes 20.
  - The default read is 1 request. A default 66-column table read is 992, then 9.
- The MAXROWS lines are unchanged: S8 and N50 at 25,001, S9, S12 and W8 at 24,670, NUM50 at 23,259.
- **Margin at my readings.** Each shape's estimate over my reading: S8 1.1097, S9 1.1090, S12 1.1088, N50 1.1181, NUM50 1.1155, L40 1.1070,
  narrow 1.3780, wide 1.1105, numbers 1.4493, timestamps 1.3883, nulls 1.1732, long text 1.1174, nested 4.0870, W8 1.1088.
  - Every shape is at least 1.10.
  - Some of my readings are new highs that are not in `Readings`: L40 42,828,936, S12 183,998,608 and W8 184,002,440. They still clear 1.10.
  - With these readings added, the lowest ratio for any shape over all runs is still `wide` at 1.1066.

**Acceptance (ticket.md, both owner rulings).** Each point traces to a test that is green in my run, as skeptic-final-1 established:
- page sizing in both modes at 50 x 25,000 (T1);
- the S9 and W8 total-size stop (T1b, W8);
- a read really over 192 MB refused across many small pages (T2, T3);
- one oversize row refused with no retry (T4);
- the margin CI guard (`BigQueryRowEstimateMarginSpec`);
- both limits unchanged.

C1 to C3 hold as before, because the code and tests are identical.

**The squash and archive are faithful.**
- Every file of `openspec/changes/bigquery-page-size-from-row-width/` at 56c87fa3a is byte-identical (`git diff --quiet`) to its archived copy at HEAD,
  except `files-modified.md`.
- `files-modified.md` was deleted by c8e01a6e8. That matches repo practice: `git ls-tree -r HEAD openspec/changes/archive | grep -c files-modified.md`
  gives 0.
- The canonical `openspec/specs/bigquery-connector/spec.md` gains exactly the two ADDED requirements. I compared them with the archived delta by eye
  and by diff, and they match, the non-Latin-1 scenario included.
- `## Purpose` is the existing real text. `grep TBD` finds nothing.
- No active copy of the change is left under `openspec/changes/`.

**PR body (gh pr view 1564).** I checked it claim by claim:
- The boundary table is correct (S8 at 95.9%: 193,019,402 / 201,326,592 = 0.9587).
- The Latin-1 narrowing is stated.
- The engine limits sentence is correct (2.6M / 3.9M, unchanged, can stop some pipeline shapes).
- The round trips match my PAGES lines.
- The hook skips are disclosed.
- The 6 measurement runs, the 8 mutations, 11 red tests, `wide` at 1.1066, the 0.36% spread (wide 13,914,888 to 13,962,992) and the 352 MB pool
  (`SourceReadLimits.scala:211`) all check out.
- **One claim is false (Change Request 1):** "Today every one of these reads stops at its first 10,000-row page with the 8 MiB page message."
  - It follows the boundary table, which lists nulls and 25 INT64 + 25 FLOAT64. I computed the compact BigQuery JSON of main's first 10,000-row page
    for the fixture generators in `BigQueryMeasuredShapes` (script:
    `/home/matt/Development/helio/.concertino/runs/HEL-2218/evidence/.concertino/scratch/HEL-2218/skeptic6-pages.cjs`, which is deterministic, so
    rerun it with `node`). The results:
    - S8: 8,580,000 B, over 8 MiB. This matches measurements.md's "8.58 MB reply", which validates the model.
    - N50: 5,580,000 B (0.665 of 8 MiB), under.
    - NUM50: 7,774,470 B (0.927 of 8 MiB), under.
  - So on main a nulls read does **not** stop at the page limit. Its first page fits. Main prices it at 241,421,338 B for 25,001 rows
    (`red-run.txt` l.50, 9,656 B a row), so it stops with the **total-size** message at about 20,850 rows, on its third page. NUM50's first page fits
    too.
  - The sentence misstates the before-behaviour for two of the four rows. The owner ruling asked the PR to state exactly where the boundary is and why,
    and this is the record the owner reads. The model leaves out a few kB of schema per reply, which cannot close N50's 2.8 MB gap.

**Evidence discipline.** No conclusion here rests on mtimes. Each one rests on content diffs, test output, cited line numbers or deterministic
arithmetic.

### Verdict: REFUTE

The code, tests, spec and archive are sound and identical to what skeptic-final-1 confirmed. The only defect is one false sentence in the PR body about
the behaviour on main. The fix is a PR-body edit only: no code, no commit, and `head_sha` stays fe563c26a.

### Change Requests
1. **PR #1564 body, "Where the boundary is" section:** replace "Today every one of these reads stops at its first 10,000-row page with the 8 MiB page
   message." with a statement that is true per row. For example: "Today the string rows (S8, S9, W8) stop at their first 10,000-row page with the
   8 MiB page message. Nulls and the numeric shape fit that page, and stop on a later page with the total-size message at about 20,850 rows, because
   main prices a 50-column row at about 9,656 B." Or limit the sentence to the string shapes. The nulls figure is from `red-run.txt` l.50. If you state
   NUM50's stop point on main, measure it or say it was not measured.

### Non-blocking notes
- "about 1% below" the owner's figures is 0.9% (24,670 against 24,900) and 1.5% (23,259 against 23,600). Giving both percentages would be more exact.
- Carried from skeptic-final-1, still true: there are no stub read tests for N50 and NUM50, and the `'ÿ'` literal and the missing space in
  `BigQueryWideReadSpec.scala:24` remain.
- `evaluation-3.md` is untracked in the archive dir. The orchestrator commits it.
