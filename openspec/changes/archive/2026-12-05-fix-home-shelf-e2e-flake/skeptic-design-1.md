## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD c706c25278d44bfdd5040ae6d843de8bc15140f6 (planning artifacts untracked in the change dir).
Scratch evidence I pulled myself (read-only `gh api` artifact downloads) is in
`/home/matt/Development/helio/.concertino/scratch/HEL-1850/skeptic-art/`.

### What I verified (with evidence)

Design claims checked against the tree:
- Test shape (design "Context"): confirmed. `e2e/hel1665-home-phone-stability-dark-summary-first.spec.ts:37-46` runs setup -> seedHome -> installRecorder -> holdFonts -> holdRequests -> releases both gates -> `goto("/home", {waitUntil: "commit"})` -> `toHaveCount(4)` with the default 5 s.
- (a)-(d) enumeration: confirmed against `frontend/src/features/home/ui/DashboardShelf.tsx:31-111`. `.home-shelf__item` exists only in the final `<ul>` branch; loading renders the skeleton, empty-succeeded renders FirstRunDropZone, failed-and-empty renders the alert.
- `loadHome` waits up to 30 s for the runs card before the shelf assertion: confirmed (`e2e/support/hel1665-home-phone-stability.ts:59`).
- Font CSS is non-blocking: confirmed (`frontend/index.html:63-73` and `frontend/app.html:39`, `media="print"` plus onload swap). No product code gates rendering on fonts: `grep document.fonts|fonts.ready|FontFace` under `frontend/src` (tests excluded) returns zero hits.
- `playwright.config.ts:185` has `retries: 0`, so one CI failure is one red leg.
- HEL-1633 has the same shape: `e2e/hel1633-panel-grid-ready.spec.ts:80-87`. Its trace exists: `playwright-report-shard-3` on run 47501717636 (3 MB), **expires 2026-12-12**.

Design claims checked against CI:
- "Same variant twice": confirmed. Both runs failed on `Home data before the web font (1280x900 light)` (logs `ci-45369037442.txt` and `ci-45575492693.txt`; the failing result in `playwright-json-shard-4/results.json` has workerIndex 1 and duration 10791 ms).
- "First Home load on a fresh worker / cold Vite module graph" is **already refuted by evidence the plan has**. In run 45369037442, worker 1 had run at least eight Home loads in this file before the failure: tests 65-77, and `dbf1024light` passed on the same worker 11 s earlier. The JSON shows the failing test at workerIndex 1, the same worker as `dbf1024light`. Run 45575492693 follows the same pattern: `dbf1024light` passed just before. CI also serves through a long-running `npx vite --port 5173` dev server that has been warm for about 10 minutes. So the module graph was not cold.
- The HEL-1850 runs have no trace: correct. Neither run has a `playwright-report-*` artifact any more (the log shows a `trace.zip` and `error-context.md` were produced; the report artifact retention is about 7 days, as the 1633 run's expiry shows). The `playwright-json-shard-4` result for the failing test records no step timings: its `steps` are only the two `expect.poll` steps from the passing sibling, and the failing result has none. It has no network data either.
- Unmentioned evidence that does exist: `e2e-runner-shard-4` (`load.ndjson`, 1 Hz CPU samples) for both runs. I read both. The runner (4 vCPU EPYC) is saturated for the whole shard: median idle 7.3% and 7.6%. The failure windows (10:05:20-10:05:31 and 08:41:32-08:41:43) are not anomalous; idle swings between 1% and 55% there, as it does elsewhere. So CI load is a constant background, not a spike that singles out this test.

Coverage:
- AC1 (root cause with evidence) -> tasks 1.1-1.4. AC2 (20x local at 2 workers under nice; 5x at 4x CPU) -> 3.1/3.2. The HEL-1633 decision -> 1.4/2.2/3.3. The ~400-line rule -> 2.4. Red-first and mutation -> 1.3/2.3.
- AC3 ("Until it is fixed, lanes treat it as a known flake (one rerun)") is covered by no task or design decision.

### Verdict: REFUTE

The structure is right: probe first, the fix chosen by cause, bounded waits with messages, HEL-1633 as a separate hypothesis. But the plan's escape hatch rests on evidence that does not exist, and its reproduction strategy aims at a hypothesis the existing logs already refute. As written, the most likely path is that the failure does not reproduce under a 4x renderer throttle. The executor then has no executable route except a speculative `waitForResponse` fix on reasoning alone, which the systematic-debugging law forbids.

### Change Requests

1. **Replace the non-existent fallback (design.md "Risks", first bullet; tasks 1.1/1.3).** The design says that if the failure does not reproduce, the root cause rests "on CI artifact evidence (timings/trace)". For HEL-1850 no such evidence exists: the report and trace artifacts are gone, the JSON has no step or network timings, and the runner samples show uniform saturation (see above). State this in design.md. Then define the path explicitly. (a) Name a reproduction harness that matches the CI condition (item 2). (b) If the base still cannot be made red, the executor must not ship a cause-specific fix. It raises an ESCALATION that offers the options: ship self-diagnosing instrumentation only (attach the probe's commit/mount/`/api/dashboards` timeline to the test on failure, so the next CI failure names its cause), or accept a HEL-1633-trace-derived cause as an analogue. That decision is an owner call, not the executor's.
2. **Make the local analogue match the CI condition, not the refuted one (design Decision 1, task 1.3).** CI ran on a warm dev server on a warm worker, under sustained whole-machine CPU saturation (4 vCPU, about 93% busy): 2 Playwright workers plus backend, Vite and Postgres. A CDP renderer throttle slows only the page, not Vite module serving or the backend seed. A cold Vite cache tests a hypothesis the logs already refute. Revise 1.3 to include a contention condition that also loads the servers, for example the spec at 2 workers alongside a fixed CPU load, both under `nice -n 19` and within the 3-4 worker cap. Also add a CI-order replay: the file's tests in their sharded order, so that `dbf1280light` overlaps `dbf1440light`'s seed and page load. In both runs that overlap was 0.16-0.35 s. Record which conditions were tried and whether each went red. Task 1.2 should cite the evidence above rather than re-derive it, and drop "first Home load on a fresh worker" as a live hypothesis.
3. **Tie the AC loops to a demonstrated base failure (tasks 3.1/3.2 and 2.3).** If the base already passes 20x locally and 5x at 4x, those loops prove nothing about the fix. Require the base to be run under the same condition the fix is verified under (the reproducing condition from item 2), with its failure count recorded in a committed `.txt`. The green loops then count as evidence only alongside that base failure. If no condition reproduces, item 1's escalation applies, and the green loops must be labelled as non-discriminating in the PR.
4. **Cover AC3.** Add a task (or a design line) stating how "lanes treat it as a known flake (one rerun) until fixed" is satisfied: for example, confirm it is on the C11 known-flake list the driver briefs carry, and say so in the PR. Or state explicitly that it is a driver-process AC this PR does not change. Right now no artifact addresses it.

### Non-blocking notes

- Task 1.1: download the HEL-1633 `playwright-report-shard-3` first and copy the trace into scratch. It expires 2026-12-12, and it is the only trace either ticket has. Also read `e2e-runner-shard-3` for that attempt.
- Fix option (a): if `page.waitForResponse` is used, register it before `goto` (`const resp = page.waitForResponse(...)` and then `goto`), or it can miss a fast response. Give it a bounded timeout and a message naming `/api/dashboards`.
- Option (c) says "the request context and page context differ". They do differ (the `request` fixture against the UI-logged-in page), but both are the same user's session, and the seed completes (awaited `post` calls returning 201) before `goto`. The probe's body-length log settles this either way.
- `seedPipelineRuns` (homeLoadProbe.ts:79) is called without `await`. Check whether it is synchronous. If it is async, it races navigation, but only for the summary and runs card, not the shelf.
