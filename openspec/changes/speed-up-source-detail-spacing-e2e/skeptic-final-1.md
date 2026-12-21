## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD f23e771b3932b11fcfdbb71351fe9f7442c5ae9c. Base resolved live with resolve-review-base.sh (main / origin): d8260a94772ba6ca4579c0c0edfe515b79185792, equal to `origin/main` after a fresh fetch. `git log HEAD..origin/main` is empty, so the branch already has everything on main.

### What I verified (with evidence)

- **Spawn guard:** assert-cwd.sh gave READY on the branch `task/hel2010-source-detail-e2e-budget/hel-2184`.
- **Diff scope (AC5):** `git diff d8260a947...HEAD --stat` shows one code file, `e2e/hel2010-source-warning-spacing.spec.ts` (+25/-19). Everything else is under the change dir. There is no product code, no schema and no migration. The spec has 359 lines (`wc -l`), under the ~400 limit. `e2e/shard-weights.tsv:199` is keyed by file, so renaming the test does not affect it. `git grep` finds no other reference to the old test title.
- **Diff semantics (AC2, AC3):** I read the full diff and the whole file.
  - The single test that looped over `THEMES` is now `for (const theme of THEMES) test(...)` inside each viewport describe (spec.ts:146-247).
  - Each test registers its own user (label `p<width><l|d>`, made unique by `uniqueEmail`) and creates its own connector and sources. The cleanup DELETEs stay in that test's `finally`.
  - The theme is now set by `page.addInitScript` with the key `helio-theme` before `registerAndLogin` (spec.ts:152). That key matches `ThemeStorageKey` in `frontend/src/theme/theme.ts:5`.
  - The throwaway `goto("/sources")` and the `setTheme` call are gone. Because the init script runs again on every navigation, it applies the theme at least as strongly as the old one-time write did.
  - The measurement body is unchanged: every `near`/`expect` is still there, including `near(sqlActions, restActions)`. REST and SQL are still compared within one theme inside one test, so the per-theme split (D1) does not weaken that comparison.
  - Page loads per test go from 8 to 4 (2 for login, then the REST source and the SQL source). I checked this against the code.
  - `setTheme` is still used by :249 and :306, so it is not dead code.
- **Fresh full-file run (my own):**
  - Setup: servers started with start-servers.sh, with the lane `DATABASE_URL` (helio_hel2184, JDBC form with `?user=`) and `DB_USER` in the same command. `assert-phase.sh servers` gave PASS.
  - The run was `nice -n 19`, `--workers=1`, with the same `DATABASE_URL`/`DB_USER` and `DEV_PORT`/`BACKEND_PORT` exported. Another lane's 2-worker Playwright batch was running on the desktop at the same time.
  - Result: **8 passed (1.3m)**, exit 0.
  - Split tests: desktop light 10.1 s, desktop dark 7.5 s, phone light 6.3 s, phone dark 6.2 s. For comparison, the old combined test took 13.5-13.7 s on desktop and 11.4-12.0 s on phone (before-default-run{1,2,3}.txt). I measured under load, so these numbers are higher than the executor's (5.8-6.5 s) and the evaluator's (5.7-7.5 s).
  - The backend used the lane DB. `createRestSource` calls `psql()` with `anchorUserId`, which raises unless the backend-registered user exists in the database db.cjs connects to (helio_hel2184), and it did not raise.
  - Raw output: `/home/matt/Development/helio/.concertino/runs/HEL-2184/evidence/.concertino/scratch/HEL-2184/skeptic-final/full-default.txt`.
- **Every M| measurement kept (AC3):** I extracted the source-detail `M|` lines (rest/sql labels) from before-default-run1.txt (old test) and from my fresh run, sorted both, and compared them with `diff`. They are **identical**: 56 lines each (2 viewports x 2 themes x 14), with the same labels and the same values. The whole file logs 72 `M|` lines in both runs.
- **Theme takes effect:** I looked at the screenshots from my run.
  - desktop-dark-sql-open renders dark: `/home/matt/Development/helio/.concertino/runs/HEL-2184/evidence/.concertino/scratch/HEL-2184/skeptic-final/desktop-dark-sql-open.png`.
  - desktop-light-sql-open renders light: `/home/matt/Development/helio/.concertino/runs/HEL-2184/evidence/.concertino/scratch/HEL-2184/skeptic-final/desktop-light-sql-open.png`.
  - phone-dark-rest-open also renders dark.
- **Red first (C12/D3):**
  - Commit f017aa995 contains design.md (with the "Measured T" line) and red-scaled-timeout.txt, and does not touch the spec. The spec edit comes later, in 3ad6e8e1e.
  - T is correct by the D3 rule: the minimum measured duration was 11.4 s, 0.75 x 11 400 = 8 550 ms, rounded down to the nearest 500 ms gives 8500 ms.
  - In red-scaled-timeout.txt the OLD title at `:145:9` fails "Test timeout of 8500ms exceeded" at both viewports.
  - green-scaled-timeout.txt: the 4 split tests pass at T, taking 6.1-7.2 s.
- **Mutations (task 3.2):** These are the executor's raw outputs; I did not re-run them because this role does not modify code.
  - mutation-a: all 4 tests are red, with failure frames at spec.ts:176 (`near(restActions, 12)`).
  - mutation-b: all 4 tests are red, with frames only at spec.ts:211 (the REST-vs-SQL comparison). The `near(x, 12)` checks did not fire, so the mutation exercises the comparison the split had to keep.
- **AC1 (no stall):** step-breakdown.txt cites jobs 156973962385, 157010731153 and 154522324164.
  - It shows each measurement, open/close and screenshot step at 0.5-0.7 s, and page loads at 4-6 s each on CI. The failing window is the 2.6-3.0 s of cleanup DELETEs after the last M line.
  - trace-summary.txt (local trace) gives the slowest /api request as 206 ms and the slowest module as 222 ms.
  - Together these support "spread over page loads, no single stall". I did not re-pull the CI logs. The breakdown's internal arithmetic is consistent: for example, 8 loads x ~4-6 s plus about 10 s of setup roughly reproduces 30 s.
- **Gates:** The only code file changed is an e2e spec, so jest, build and sbt do not apply. The evaluator pasted eslint/prettier/tsc results for the file, including the CON-313 `-n` disclosure. Both commit messages disclose `-n`, which I confirmed in the f017aa995 body. My fresh Playwright run is the load-bearing gate.
- **UI judgment:** Not applicable, because no product UI changed. The screenshots only show that the theme is applied.
- **Servers stopped:** `stop-servers.sh` printed `STOPPED ports=7616,10523`, and both ports refuse connections afterwards.

### D4 soundness (headroom check)

D4 is a sound check, with one weakness.

- **Why it is sound:** It fixes the threshold (20 s, two thirds of 30 s) and the fallback (escalate; never add `test.slow()` silently) in advance. Any failure counts as a finding.
- **The local evidence supports the projection:** Locally the split tests take about 0.45-0.55x the old test (old 11.4-13.7 s; new 5.7-7.5 s unloaded and 6.2-10.1 s loaded). On the slowest observed CI runner (old desktop 30.8-31.0 s) that projects to about 14-17 s, under 20 s.
- **The weakness:** D4 judges a single CI sample, and the old test swung 18-32 s across runners (job C was about 40% faster than A/B). If PR CI lands on a fast runner, four timings near 10-12 s would pass D4 without showing that a slow runner stays clear. That is not blocking, because the structural halving of page loads is the real fix and the arithmetic holds at the worst observed runner speed. It does mean the 3.3 report should give runner-speed context (see notes).

### AC trace

| AC | Status | Evidence |
| --- | --- | --- |
| AC1: time spread over steps, no stall | Met | step-breakdown.txt and trace-summary.txt |
| AC2: cheaper tests, no `test.slow()` | Met | spec.ts:146-152; page loads 8 -> 4 |
| AC3: every assertion and M line kept | Met | the 56-line M-set diff is identical; the near/expect body is unchanged |
| AC4: CI headroom | Pending by design | task 3.3 / D4, after the PR's CI run |
| AC5: no product code, file under ~400 lines | Met | diffstat; 359 lines |

### Verdict: CONFIRM

### Non-blocking notes
- For task 3.3: alongside the four split-test timings, report the duration of the unchanged `pending-save confirm row` test (:249, `test.slow()`) from the same CI job. Its known reference points (21 s unloaded, 31 s on a slow shard per HEL-2032) show how fast that runner was, so a fast-runner sample is not taken as headroom. If the runner looks fast (for example, :249 under ~20 s), say so explicitly in the D4 report.
- Pre-existing, out of scope (test-only ticket): on the phone screenshot of the REST source open form, the source title in the card header is truncated to a single character ("h") next to the type badge and the Edit settings / Preview buttons. This is product UI on main and was not changed here. Consider it for follow-up triage only if the owner cares about 390 px source-detail headers.
- The evaluator noted that the connector label was unresolved in one dark screenshot. That still holds as a cosmetic evidence nit; no assertion depends on it.
