## Context

See proposal.md (Why). The :145 test today, per viewport: register + UI login (`registerAndLogin` -> `uiLogin`: loads `/login`, submits, waits for `/home`, so two page loads), create a REST connector + source (with a seeded paging warning via `psql()`) and a SQL source over the API, then for each of two themes: goto `/sources`, set the theme in localStorage, goto the REST source, measure closed, open Edit settings, measure, screenshot, Cancel, measure; goto the SQL source, the same, plus the in-form TLS gaps. That is 8 page loads (2 login + 6), 4 form open/close cycles and 4 screenshots in one 30 s budget.

CI ground truth (design-gate skeptic round 1, from the M-line timestamps of main run 50858558617, e2e (14), both attempts): desktop failed at 31.0 s and 30.8 s, phone passed at 27.1 s on both attempts; page loads cost about 4-6 s each on CI (`[dev]` project, Vite dev server), measurement and screenshot steps are sub-second. Locally the test takes 8-13 s (HEL-2172 investigation).

## Goals / Non-Goals

**Goals:**
- Each source-detail test finishes with clear headroom on CI at both viewports (defined in D4).
- The same checks: every `near`/`expect` and every `M|` line of today's test survive, with the same labels.

**Non-Goals:**
- The :243 confirm-row sibling (HEL-2065) and the :300 add-source modal test. They are left as they are.
- Any product change. If the timings show one request or render stalling, stop and report it as a product finding instead.
- Replacing the UI login with an API login (would drop 2 more page loads per test); only considered if D4's fallback trigger fires, and then as an escalation, not silently.

## Decisions

### D0. Confirm where the time goes before changing anything, on CI first

Build the step breakdown first from CI: the M-line timestamps of main run 50858558617, attempt 1 (job 156973962385) and attempt 2 (job 157010731153), read through `gh api repos/{owner}/{repo}/actions/jobs/<id>/logs` piped to grep (`gh run view --job <attempt-1 id> --log` silently returns attempt 2's log), plus the passing main run 50115181706 for contrast. Never save a whole CI log (it may contain env dumps); keep only grepped lines. Account explicitly for the window between the last M line and the timeout (the cleanup DELETEs), stating what the log can and cannot time there (reporter timestamps lead the computed test start by about 1.4 s). A local `--trace on` run is supplementary, for per-request detail. `step-breakdown.txt` is a derived summary written with Write, citing the job ids; it is not runner output. A single step that dominates is a product finding and stops the change.

### D1. Split per theme, not per source

Parametrize the test over `THEMES` inside each viewport describe: `source detail panel (<theme>): warnings keep a 12px gap from the open form, form closed unchanged`. Each test seeds its own user and sources (per-test users, so the 120 req/60 s per-user limit is not shared).

Alternative: split per source (REST test, SQL test). Rejected: `near(sqlActions, restActions)` (the two warnings keep the same distance from the actions row, within 1 px) needs both measurements in one test; two separate `near(x, 12)` checks only bound the difference to 2 px, so that split weakens a check.

Alternative: `test.slow()` only. Rejected as the first choice: the driver and HEL-2065 prefer cheaper tests; tripling the budget hides further slowdowns for 90 s. Kept as the D4 fallback only.

### D2. Theme via init script

Call `page.addInitScript` to set `helio-theme` before `registerAndLogin` (the pattern in `hel1260-orphan-owner-repair.spec.ts:62`; it re-applies on every navigation), and drop the `page.goto("/sources")` that existed only to reach the origin's localStorage. The theme actually applied is still evidenced by the screenshots; no assertion is added or removed (the current test has no theme assertion).

### D3. Red first, on a scaled budget fixed in advance

1. Run the full spec file at the default timeout at least 3 times (Playwright 2 workers) before any spec edit; record each `:145` duration (desktop and phone) from the JSON reporter. Save the raw output verbatim.
2. Fix T by this rule, before any spec edit: **T = floor(0.75 x the minimum measured current :145 duration across both viewports and all runs), rounded down to the nearest 500 ms.** Write the measured numbers and the resulting T into design.md (an "Measured T" line under this decision) and commit it with the red run. Rationale: 0.75 sits below the minimum, so the current test cannot pass at T unless it runs >25% faster than its fastest measured run, while the split tests (about half the page loads) are predicted at roughly 0.5-0.6 of the old duration and should pass.
   **Measured T:** three default-timeout full-file runs (`before-default-run{1,2,3}.txt`) gave :145 durations desktop 13.7 s, 13.6 s, 13.5 s and phone 11.4 s, 11.8 s, 12.0 s; minimum 11.4 s; 0.75 x 11 400 ms = 8 550 ms; **T = 8500 ms** (`--timeout=8500`).
3. The scaled run uses `--timeout=T --grep "source detail panel"` (only the :145 tests, before and after), so :243 (test.slow(), triples T) and :300 (no slow) are not judged under T. The full-file default-timeout runs remain the C12 full-file runs.
4. If the current :145 does not fail at T at both viewports in the committed red run, stop and escalate. T is never re-tuned and the red is never re-run until it goes red.
5. The split tests carry no `test.slow()` and no `test.setTimeout` during the scaled runs (under `--timeout=T`, `test.slow()` would triple T and the green would prove nothing). If a split test fails at T in the green run, do not re-tune T and do not repeat the run: stop and escalate with the measured durations.

### D4. What counts as clear headroom on the PR CI run

The PR CI e2e leg that carries this file reports four timings (2 viewports x 2 themes). Clear headroom: every one is at most 20 s (two thirds of the budget). Projected from run 50858558617's timestamps: about 15-18 s each on a runner that slow (4 page loads instead of 8). Fallback trigger: if any of the four exceeds 20 s on the PR CI run, do not add `test.slow()` silently: report the timings and raise it to the driver (options: add `test.slow()` with the reason, or also replace the UI login with an API login). If any of them fails, that is a finding, not a flake.

## Risks / Trade-offs

- [Each split test still pays the UI login (2 page loads, several seconds on CI)] -> the per-test page loads drop from 8 to 4, projected 15-18 s on a slow runner; D4 defines the check and the fallback in advance.
- [The shard weight for this file was set by HEL-2067] -> total page loads per viewport stay at 8 (2 x (2 login + 2)); each viewport pays one extra cold login (a few seconds more for the file); no shard-weight regeneration needed.
- [A scaled-timeout red is a model of CI, not CI] -> the PR's own CI timings (D4) are the real measurement and are reported.
