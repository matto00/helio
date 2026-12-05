## Context

The failing test (`hel1665-home-phone-stability-dark-summary-first.spec.ts:33`, loop over `light|dark` x `1024|1280|1440`) does: `setup` (viewport + theme init script) -> `seedHome` (register/login an isolated user, create a static source, pipeline, output, four dashboards, six panels via `request`, then `seedPipelineRuns` writes DB rows directly) -> `installRecorder` -> `holdFonts` (routes Google Fonts requests and parks them) -> `holdRequests` (routes `GET /api/dashboards` and `/api/home-summary` behind promises) -> releases both gates immediately -> `page.goto("/home", { waitUntil: "commit" })` -> `expect(home.locator(".home-shelf__item")).toHaveCount(4)` with the default 5000 ms expect timeout, measured from navigation commit.

`DashboardShelf` renders `.home-shelf__item` only once the dashboards status is `succeeded|failed` with a non-empty list; while loading it renders a skeleton with no `.home-shelf__item`. So "0 elements for 5 s" means one of: (a) the app had not booted/rendered Home within 5 s of commit; (b) the dashboards request was not issued or not answered within 5 s; (c) it answered with an empty list (would render FirstRunDropZone, also 0 items); (d) it failed (would render the alert, 0 items).

Orchestrator observations (claims for the executor to verify, not conclusions):
- Both main failures are the same variant, 1280x900 light, and took ~10.8-11.0 s total, i.e. ~5-6 s of setup plus the 5 s assertion. Same-variant twice must be explained, not ignored (the design gate already refuted the cold-worker explanation; see Decision 1). Candidate: in both runs it overlapped `dbf1440light`'s seed and page load.
- `seedPipelineRuns` is called without `await` in `seedHome`; check whether it is synchronous (if async it races navigation, though only for the summary/runs card, not the shelf).
- `loadHome` in the shared helper (the sibling matrix tests) waits up to 30 s for the runs card before asserting; this font test asserts on the shelf with only the 5 s default after commit, so app boot time sits inside its budget.
- `hel1633-panel-grid-ready:60` has the same `waitUntil: "commit"` + default-5 s first-render assertion shape (line 87 `toBeAttached` on the skeleton). Its run has a `playwright-report-shard-3` artifact (trace) on run 47501717636; the HEL-1850 runs have `playwright-json-shard-4` (per-test timings / worker index) but likely no trace.
- Font CSS is loaded non-blocking in `index.html`, so a held font request should not block script execution (verify for the `/home` entry HTML actually served, which may be `app.html`).

## Goals / Non-Goals

**Goals:**
- A probe-confirmed root cause, with recorded evidence (CI artifacts + a local reproduction that fails on the base and passes after the fix), per the systematic-debugging law.
- A fix to that cause. If a longer wait is part of it, it is bounded, carries a message, and waits on the right readiness signal rather than just inflating a number.
- AC: the spec file passes 20 sequential runs locally (`--workers=2`, `nice -n 19`), and 5 runs under 4x CPU slowdown.
- An evidence-backed shared-or-not decision for `hel1633-panel-grid-ready:60`.

**Non-Goals:**
- Touching other known flakes in the C11 list.
- Rebalancing CI shards or changing global Playwright `expect.timeout`.
- Raising the default expect timeout globally.

## Decisions

1. **Probe before fix (binding).**
   - **What CI evidence exists (design gate round 1, verified).** For HEL-1850 there is NO trace, report or network/step timing: the `playwright-report-*` artifacts have expired, and the failing result in `playwright-json-shard-4/results.json` (workerIndex 1, 10791 ms) carries no steps. What does exist: worker ordering (the failing test ran on a WARM worker that had already done about eight Home loads in this file, `dbf1024light` passing on the same worker ~11 s earlier, in both runs), a long-running warm `npx vite` dev server, and `e2e-runner-shard-4/load.ndjson` showing the 4-vCPU runner saturated for the whole shard (median idle ~7%; the failure windows not anomalous). In both runs `dbf1280light` overlapped `dbf1440light`'s seed and page load by 0.16-0.35 s. So "first Home load on a fresh worker / cold Vite module graph" is REFUTED and is not a live hypothesis; the live condition is sustained whole-machine CPU contention plus the overlap with a sibling test's seed/load. The skeptic's pulled artifacts are in the main checkout's `.concertino/scratch/HEL-1850/skeptic-art/`; cite them rather than re-derive. The only trace for either ticket is HEL-1633's `playwright-report-shard-3` on run 47501717636 (expires 2026-12-12): download it first.
   - **Reproduction harness matching the CI condition.** A CDP renderer throttle slows only the page, not Vite module serving or the backend seed, so it is not on its own a CI analogue. The executor tries, and records the outcome (runs, failures) of each: (i) **contention**: the spec at `--workers=2` alongside a fixed CPU load (e.g. a bounded `stress`-style busy loop pinned to the remaining cores) so backend, Vite, Postgres and the browser are all starved, within the 3-4 worker cap and under `nice -n 19`; (ii) **CI-order replay**: the file's tests in their sharded order (via `--grep`/`--repeat-each` or a list) so `dbf1280light` overlaps `dbf1440light`'s seed and page load; (iii) (i)+(ii) combined, optionally plus the 4x CDP throttle. A diagnostic recorder (attached to the test, not a product change) logs commit time, `Home` region mount, `/api/dashboards` request-issue/response times and body length, and the dashboards status, so a red run names which of (a)-(d) happened.
   - **Base red, recorded.** The base must be shown red under a named condition, with its failure count recorded as committed `.txt`, before any fix is written.
   - **If no condition reproduces (escape hatch).** The executor must NOT ship a cause-specific fix on reasoning alone. It raises an `ESCALATION` with options: `instrument-only` (ship the self-diagnosing recorder so the next CI failure attaches its commit/mount/`/api/dashboards` timeline and names its cause), `hel1633-analogue` (accept a cause derived from the HEL-1633 trace, if that trace shows the shared mechanism), or `halt`. That is an owner call.
2. **Fix at the cause.** Candidate fixes by cause, chosen only after the probe:
   - (a)/(b) app boot or request issue slower than 5 s from commit: wait on a deterministic readiness signal that is independent of the assertion under test (e.g. `const resp = page.waitForResponse(...)` registered BEFORE `goto`, or the Home region attached, with an explicit bounded timeout and a message naming `/api/dashboards`) before asserting the count — the same structure `loadHome` already uses with its 30 s runs-card poll. This is a bounded wait on the true precondition, not a bigger number on the symptom assertion.
   - (c) empty response: the seed or auth context races navigation (e.g. the `request` context and page context differ, or writes are not committed): fix the seed/auth ordering in the helper.
   - (d) failed response / product race: fix in `frontend/src/features/home/**` with a red-first, mutation-failable unit test, plus a `home-page` spec delta if behaviour changes.
3. **Shared-helper scope.** If the cause sits in a shared helper (`homeLoadProbe.ts`, `hel1665-home-phone-stability.ts`), fix it there so all four `hel1665-home-phone-stability-*` parts and every other caller benefit; the AC loop runs the named spec file, and the evaluator additionally runs the sibling parts once.
4. **HEL-1633.** Treated as a separate hypothesis. It is folded in only if the probe shows the same mechanism (e.g. app boot after commit exceeding the 5 s window, with the trace as evidence), in which case it gets the same AC bar (20x sequential local, 5x at 4x CPU). Otherwise the PR states, with the trace evidence, why it is different, and no ticket is filed.
5. **Evidence locations.** Scratch and tool output under the main checkout's `.concertino/scratch/HEL-1850/`; artifacts a reviewer must be able to check go into the change dir as committed `.txt` (red run, green loops, probe output) and `.concertino/runs/HEL-1850/evidence/` where a follow-up would reference them.

## Risks / Trade-offs

- A cause that only manifests under CI load may not reproduce locally. There is no HEL-1850 CI trace/timing to fall back on (see Decision 1), so a non-reproduction goes to the Decision 1 escalation, never to a fix built on reasoning alone.
- **AC loops must discriminate.** The 20x local and 5x 4x-CPU loops are evidence only next to a base failure: the base is run under the same reproducing condition the fix is verified under, with its failure count recorded. If the base passes those loops too, the PR labels them as non-discriminating and the evidence for the fix is the reproducing-condition comparison (base red vs fix green).
- **AC3 (known flake until fixed).** This is a driver-process AC: the test is already on the C11 known-flake list the driver briefs carry (`hel1665-home-phone-stability-dark-summary-first:33 "Home data before the web font"`, any width/theme). This PR does not change that list; the PR body states it, and that the driver removes the entry after merge.
- Waiting on `/api/dashboards` response could mask a genuine product delay; mitigated by a bounded timeout with a message that names what was late, so a real regression still fails loudly.
- Throttled runs are slow; the 20x and 5x loops must be chunked under the 600 s Bash timeout (sequential, never wider than 2 workers).
