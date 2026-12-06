# HEL-1988: e2e: give specs that assert first render within 5 s of a waitUntil "commit" navigation a bounded boot wait

## Description

Follow-up from HEL-1850 (PR matto00/helio#1381, merged as c1856b5ec).

### Why

HEL-1850 found why two e2e specs flaked on main. Each navigated with `page.goto(..., { waitUntil: "commit" })` and then asserted first render with the default 5 s expect timeout. That 5 s included app boot. Under CI CPU contention, the Vite dev module graph (about 1100 requests) loads 4-5 s after commit, and only then does the app issue its API requests, so the window ran out.

The fix was a wait on the app's own request, registered before `goto`, bounded at 30 s, with an error message naming what was late. A read-only boot-timeline recorder prints when the assertion fails. See `gotoHomeAndAwaitDashboards` in `e2e/support/homeLoadProbe.ts`, `e2e/support/homeBootTimeline.ts`, and `e2e/hel1633-panel-grid-ready.spec.ts`.

Other specs may have the same weakness. About 8 files under `e2e/` use `waitUntil: "commit"` today.

### Do

- Audit the e2e specs that navigate with `waitUntil: "commit"` and then assert first render with the default 5 s timeout.
- Give each one the HEL-1850 pattern: a bounded wait on the precondition request, registered before `goto`, with a message, plus the timeline recorder where it helps. The asserted check keeps its own 5 s window.
- Keep each spec's own guarantee. HEL-1850 nearly weakened `hel1633`'s mutant-catching by delaying the helper's start.
- Use HEL-1850's evidence bar per spec you change. Show base red under a named contention condition (see the HEL-1850 archive's `evidence-base-red.txt`), then fix green under the same condition.

### First candidate: mechanism unchecked

`e2e/hel1763-output-editor-preview-scroll.spec.ts:158` ("desktop 1280x800: the canvas renders non-empty inside its preview wrapper..."). It failed on main run 47578386499 (bbd25d47c, e2e leg 5, attempt 1) at line 73, `expect(canvas).toBeVisible()` with element not found at 5000 ms. 158 tests passed, and the job was green on one rerun.

Its mechanism has not been checked. Do not assume it is the HEL-1850 cause. Note: this spec's `openEditor` uses a plain `page.goto` (load, not `commit`). It then waits for the spine rows, opens the Output sheet, and the canvas check is the first assertion after the chart preview starts rendering. So the slow stage may be the editor or chart, not app boot. Probe it before changing anything.

## Acceptance criteria

- [ ] Each spec in scope is listed, with whether it has the weakness.
- [ ] Each spec changed shows base red under a named condition and fix green under the same condition, with evidence committed.
- [ ] The `hel1763:158` root cause is shown with evidence, whether or not it matches HEL-1850's cause.

## Driver additions (2026-12-06; claims to verify, not facts)

- Related candidate: `e2e/hel1631-draft-mode-server-step-and-navigation.spec.ts:48` ("a server-only step updates through the draft-preview transport"), main run 47593711850 (8fa37ce76), e2e leg 7, attempt 1: line 79 saw one stray `GET /api/pipelines/:id/steps/:stepId/preview` where only `/draft-preview` requests were expected; green on rerun. Verify, do not assume a shared cause. If it is a product race (draft mode issuing a saved-step preview), it is a product bug: say so with evidence; fix it here only if small and proven with a red unit test, else report it (do not file; the driver decides).
- Do not change a spec you cannot show red.
