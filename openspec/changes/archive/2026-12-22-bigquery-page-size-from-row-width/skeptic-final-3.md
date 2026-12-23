## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed HEAD: fe563c26aba88ef8c2819ca1db163aa5d5e2e65c, which is also the PR #1564 head (`gh pr view 1564 --json headRefOid`).
Base resolved live with `resolve-review-base.sh`: 8969f98fea5a28c3f74cb8ef3b98adf093f9a74e (origin/main).
This is a backend-only change, so I started no servers and no DB.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/bigquery-page-size-wide-rows/HEL-2218`.

**Code against ticket.md (both owner rulings) and C1-C3.** I read `git diff 8969f98fe...HEAD -- backend/src/main` in full.
- `BigQueryPageSize.rows` is the only `maxResults` source at all four sites (query, poll, page, `tabledata.list`):
  - it targets half the page limit at the running maximum bytes per row;
  - before the first reply it seeds at `DefaultRowCap + 1`, and at 64 B a cell in table mode;
  - it asks for at least 1 row, and at most `min(remaining, 10000)`.
- Nothing retries or splits a page.
- `BigQueryRowEstimate` uses `HeapMargin = 1.10` with `ceil`, which matches C1/C2.
- C3: `BigQueryRowEstimateSpec` and the long-text wording are as tasks.md says. They are unchanged since the confirmed round.
- Limits unchanged: `git diff --stat 8969f98fe HEAD -- backend/src/main/scala/com/helio/domain/engine backend/src/main/resources` is empty.
  `BigQueryReadBudgetBytes` is still `SqlReadBudgetBytes` (`SourceReadLimits.scala:131`).

**Fresh gate run on fe563c26a, with the live margin check ON.**
- Command: `HELIO_MEASURE=1 HELIO_TEST_JVM_XMX=2g nice -n 19 sbt -J-Xmx3g "testOnly com.helio.domain.connectors.BigQuery* com.helio.domain.connectors.RestRequestIssuer* com.helio.domain.connectors.RestPagedFetch*"`
- Result: exit 0, `Tests: succeeded 151, failed 0`, `[hel1468-guard] failed=0 aborted=0 unreadable=0`.
- Raw output: `/home/matt/Development/helio/.concertino/runs/HEL-2218/evidence/.concertino/scratch/HEL-2218/skeptic-final-3-run.txt`.
- PAGES:
  - S8 query mode: 1001, 4871 x 4, 4516. Table mode: 1001, 4882 x 4, 4472.
  - S9 and W8 take 7 requests. T2 takes 41. T3 takes 20.
  - A default 50-column read is 1 request. A default 66-column table read is 992, then 9.
- MAXROWS: S8 and N50 at 25,001, S9, S12 and W8 at 24,670, NUM50 at 23,259.
- **Margin (my readings, estimate / retained):**

  | Shape | Ratio |
  | --- | --- |
  | S8 | 1.1097 |
  | S9 | 1.1093 |
  | S12 | 1.1091 |
  | N50 | 1.1174 |
  | NUM50 | 1.1156 |
  | L40 | 1.1076 |
  | wide | 1.1105 |
  | long text | 1.1174 |
  | W8 | 1.1088 |
  | narrow, numbers, timestamps, nulls, nested | over 1.17 |

  - My run sets new highs above the recorded `Readings` for S12 (183,958,184), W8 (184,003,936) and L40 (42,806,008).
  - Skeptic-final-2's new highs, recomputed by me from its numbers: L40 42,828,936 gives 1.1070, S12 183,998,608 gives 1.1088, and W8
    184,002,440 gives 1.1088.
  - Over every reading (six recorded runs, skeptic-final-2's and mine), the lowest ratio is still `wide` at 1.1066 (15,451,682 / 13,962,992).
    Every shape stays at 1.10 or more.

**PR body (`gh pr view 1564`), claim by claim.**
- Boundary table: S8 at 95.9% (193,019,402 / 201,326,592 = 0.9587); S9, W8 and NUM50 stop points match MAXROWS. Correct.
- **Corrected "On main today" paragraph: now true.** I checked it with my own deterministic model of the compact rows array for the
  `BigQueryMeasuredShapes` generators (`/home/matt/Development/helio/.concertino/runs/HEL-2218/evidence/.concertino/scratch/HEL-2218/skeptic3/pages.cjs`).
  - String shapes: S8's rows 1-10,000 are 8,580,001 B, which is 1.023 x 8 MiB and matches measurements.md's 8.58 MB. S9 and W8 are larger.
    W8 on main is shown with the page message in `w8-on-main-code.txt`.
  - Nulls: page one is 5,580,001 B. NUM50: page one is 7,774,701 B. Both are under the limit, as stated (about 5.6 MB and 7.8 MB).
  - Main prices N50 at 241,421,338 B for 25,001 rows (`red-run.txt`), which is 9,656 B a row plus an 11,682 B schema.
    `BigQueryHeldRows.take` at base charges row by row and refuses with `BigQueryTotalMessage`, so nulls stop at row 20,849. "About 20,850" is correct.
  - NUM50 on main: page two (rows 10,001-20,000) is 8,330,001 B, 0.993 of 8 MiB, so it is also under. Main's roughly 10.3-10.4 kB a row
    passes 192 MB during page two. "Stop later with the total-size message" holds. The PR states no NUM50 stop point on main, which is right,
    because none was measured.
- Engine limits sentence (2.6M / 3.9M, unchanged): correct.
- Round trips: match my PAGES lines.
- Each of these matches its evidence file:
  - the 11 red tests (`red-run.txt`: failed 11);
  - 13 tests red under the 1.05 mutation (`mutation-6`: failed 13);
  - the 14,498 full-suite figure (`evaluation-1.md:54`);
  - the 151-test final-gate rerun (mine is 151 too).
- **0.9% / 1.5%:** 24,670 against 24,900 is 0.92% below, which is right. 23,259 against 23,600 is 341 / 23,600 = **1.44%** below, which rounds to
  1.4%, not 1.5%. 1.5% is only reached by dividing by the stop point instead (341 / 23,259 = 1.47%). That uses a different base from the strings
  figure in the same sentence.
- **"The largest run-to-run spread measured was 0.36%": false.**
  - `wide` moves 0.36% (13,913,288 to 13,962,992, refit runs 1-3).
  - `timestamps` moves 4,439,848 to 4,489,848 across the same three refit runs (`evidence/heap-impl-run-1..3.txt`, measurements.md table).
    That is **1.13%**, three times the stated maximum.
  - The noise is about 50 kB in absolute terms, so it looks large only on the small shapes. The conclusion (`wide`'s 0.6% cushion beats its own
    0.36% noise, so the live check does not flicker) still holds. The sentence as written does not.
  - measurements.md's own "about 0.1%" (S12) also understates it. Skeptic-final-2 confirmed the wide figure but did not test "largest".

**Evidence discipline.** No conclusion here rests on mtimes. Each one rests on test output, content arithmetic, cited files or line numbers.

### Verdict: REFUTE

The code, tests, limits and margin are sound and ship-ready. The corrected "On main today" paragraph is now accurate.
One PR-body sentence is still false, and one figure is mis-rounded. The fix is a PR-body edit only: no code, no commit, and `head_sha` stays fe563c26a.

### Change Requests
1. **PR #1564 body, "Where the boundary is":** replace "The largest run-to-run spread measured was 0.36%." with a true statement.
   For example: "Run to run, a reading moves by about 50 kB (0.36% on `wide`, the shape nearest the margin; up to 1.13% on the small
   `timestamps` shape, which sits at 1.37x)." Or limit the claim explicitly to `wide` or to the 50-column shapes.
2. **Same section:** "1.5% (numbers)" becomes "1.4% (numbers)". 23,259 is 1.44% below 23,600, the same base as the strings' 0.9%.
   Otherwise state the base you used.

### Non-blocking notes
- `BigQueryMeasuredShapes.RefitRuns` / `Readings` no longer hold the highest readings for S12, W8 and L40 (my run and skeptic-final-2's).
  All still clear 1.10, so the guard is not wrong today. The file's own rule ("a later run that reads higher replaces its figure here") is
  not followed for gate-run readings. Consider folding them in or narrowing that sentence.
- measurements.md "about 0.1%" understates run-to-run noise (see above). It is an archived artifact, so this is not blocking.
- Carried forward: there are no stub read tests for N50 and NUM50, and the `'ÿ'` literal remains.
- The untracked `evaluation-3.md`, `skeptic-final-2.md` and this report are for the orchestrator to commit.
