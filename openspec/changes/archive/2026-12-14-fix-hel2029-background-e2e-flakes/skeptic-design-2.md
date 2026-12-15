## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, .openspec.yaml (skip_specs: true) and the round-1 report
skeptic-design-1.md in `openspec/changes/fix-hel2029-background-e2e-flakes/` (uncommitted; HEAD
77b392666a68e8da3cab7b43f5ff9cfa4dbda79e).

### What I verified (with evidence)

- **Spawn-cwd guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/hel2029-background-e2e-flakes/HEL-2151`.
- **Fact 5 (pending viewer requests) re-derived**: I ran `net.js` on all three traces. `2-trace.network` has 5
  pending requests in `trace-color`, 6 in `tr-rep-13-2040` and 10 in `tr-rep-8-2118`, all `status -1`. They are the
  ECharts dep chunks (`parseGeoJson`, `graphic`, `createSeriesData`, `customGraphicKeyframeAnimation`, plus
  `echarts_components.js` in two traces) and `src/` chart modules (`chartTimeDataOptions.ts`, and in 2118 also
  `chartTypeOptions.ts`, `chartOverlayOption.ts`, `timeAxisOption.ts`, `heatmapHistogramOptions.ts`). The
  `test before ... Screenshot` lines at 481.3 and 574.4 are present, which matches the precision note the design added.
- **Stale-hash check (round-1 note)**: I wrote my own script to tabulate the `?v=` hash per dep chunk in `1-trace.network`
  (editor) and `2-trace.network` (viewer) of `tr-rep-13-2040`. The hash is per chunk (rolldown), and every chunk has the
  same hash in both contexts. For example `echarts_components.js` is `850a72d0` and `parseGeoJson`/`graphic` are
  `339c7823` in both. So there is no evidence of a stale-hash re-optimization. The editor context loaded the same
  ECharts chunks successfully, and the viewer context, a fresh browser context, never got them. This fits H2 as written.
- **No connection-saturation alternative**: the viewer's `/api/` requests in `trace-color` all completed (`200`, 22-122 ms).
  No long-lived or streaming request holds the per-host connection pool, so no hypothesis is missing from H1-H4.
- **Target code as cited**: `color-kind.spec.ts` is 77 lines, `editor-share.spec.ts` is 209 and the support helper is 212,
  so C14 has headroom. `playwright.config.ts:203` sets `trace: "retain-on-failure"`, so tracing is on locally and on CI,
  and the probe's "tracing on as configured" arm is the default. `:185` sets `retries: 0`. In `ci.yml:16-18`,
  `cancel-in-progress` is on for `pull_request` and there is no `workflow_dispatch`, which matches the D5 claims.
- **Round-1 change requests are resolved:**
  - **CR1** is resolved. D1 races the CDP pause against a timer with "did not return" recorded, (b) fetches pending
    URLs from Node, and (c) records the crash event and a new-page evaluate. H2 is rewritten as server-side
    non-delivery, and there is a classification table. Task 1.4 mirrors this.
  - **CR2** is resolved. D5a, C15 and task 2.5 record the pre-fix hit rate, run a post-fix probe with the same settings
    and environment, require zero hits with an iteration-count justification ((1-p)^n <= 5 %), and escalate if the
    rate is too low.
  - **CR3** is resolved. D3 names the responsiveness check as the load-bearing guard and the screenshot timeout as a
    backstop. Task 2.4 uses a fire-and-forget `while (true) {}` with tracing on, says network delay does not count,
    and records whether the timeout alone bounds the hang.
- **AC traceability**:
  - AC1 (where the time goes, from CI traces): design "What the Planning phase established", plus 1.1, 1.4, 1.5 and 2.1.
  - AC2 (fix the cause, a raised timeout alone does not count): D1, D2, D3, C11, and 2.2 to 2.5.
  - AC3 (scroll: noise or real cost, measured on CI against a plain baseline, a slowdown still fails): D4, and 1.2 and
    3.1 to 3.4, with the plain board seeded with the identical panel set.
  - AC4 (`--repeat-each=10`, 2 workers, runtime): 4.2, plus D6 before and after runtimes.
  - Every AC has a task. There is no scope beyond the ticket. The spec-delta path is planned for the H1 (product) branch.
- **Placeholders, contradictions and ambiguity**: no TODO or TBD. Proposal, design and tasks agree. The guard
  mechanism is a Node-side race, which returns even if the traced `evaluate` itself stalls in a pre-call snapshot, so
  D3 can bound the hang. Task 2.4 proves this empirically.

### Verdict: CONFIRM

### Non-blocking notes

- **D1 table gap**: the design says "no outcome is left unclassified", but one combination has no row: pause does not
  return, Vite answers the pending URLs, the new page answers, and there is no crash event. Suggested mapping: H3,
  scoped to this page's renderer (a page-local wedge outside JS while the network and the server are healthy). Record
  the raw outcome either way.
- **"re-probe" rows**: two rows end in "re-probe" without a bound. Cap re-probes under the run's DEBUG_ATTEMPTS
  budget, then escalate with the evidence, as the Risks section already says for the no-repro case.
- **"frames in app code"** should also cover frames inside ECharts or other `node_modules` code reached from
  chart mount. Those are still H1 (a product-side fix, for example how or when the chart mounts), not H3.
- **Local no-repro effort** in D1 ("bounded effort") has no number. State the local iteration count up front in
  measurements.md so the reader can judge the no-repro claim.
