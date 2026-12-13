## Context

Evidence (orchestrator, Setup; checked by the design-gate skeptic, skeptic-design-1.md): CI trace
`test-results/hel1819-form-live-region-g-3b2f5-...-dev/trace.zip` from artifact `playwright-report-shard-1` of run
49032421961 (unzipped under the main checkout's `.concertino/scratch/HEL-2109/trace1/`). The owner context's
`POST /api/panels/:id/submit` was answered `429 {"message":"Rate limit exceeded"}`, `Retry-After: 19`.
`InMemoryRateLimiter` is a fixed 60 s window opened by a key's first request; the owner's first charged request was at
22:23:36 and the submit, 41 s later, was its 120th charged request (125 `/api` entries excluding the uncharged
`auth/register`; the skeptic's count). The owner principal carries about 15 seeding calls, 7 `openStack` page loads at
about 16-18 requests each (6 from the two theme gap tests, 1 from the live-region test), the submit, and 4 afterAll
DELETEs, which were ALSO refused with 429. Independently of the rate limit, the afterAll never deletes the seeded
pipeline, so the chart-source DELETE is a `409` (source still referenced, `DataSourceDeleteOps`) on EVERY run and the
pipeline and its Output leak on every run (round-2 skeptic finding). Every `dashboard-changes` response is
identical, so the load is page loads, not a polling defect. The DOM snapshot shows the alert region holding
"Rate limit exceeded" next to the empty status region: `FormPanelView.handleSubmit` sets `statusText` only on success,
so the product rendered a refused submit correctly.

## Goals / Non-Goals

Goal: a root cause proven on the CI artifacts plus a local red from the file's natural traffic, every principal in the
file held inside the rate budget with a guard, and a loud failure if it is ever exceeded. Non-goal: changing the rate
limit, timeouts, or product request volume.

## Decisions

- **D1 Probe first.** Confirm 429 on the other three failures (PR #1443, PR #1445 job 150875728760, main run
  49053094522 job 150886537532) from their logs/traces. If any is NOT a 429, stop and re-diagnose that one before
  fixing (systematic-debugging law); the fix below covers only the 429 cause.
- **D2 Red from natural traffic.** The red is a per-principal guard (D4) added to the UNMODIFIED test layout: the
  owner principal's worst 60 s window measured over `MAX_WINDOW_TARGET` (and/or a 429 counted). That count does not
  depend on runner speed, so it is deterministic. A test-side pre-load that burns the budget is allowed only as
  supplementary evidence, never as the red. Record rates (N/N) as `.txt` evidence and commit the red before the fix.
- **D3 Test vs product.** The product is correct if a refused submit shows the error in the alert region and no status
  (verified in the CI DOM snapshot; re-check on the local red). If the status is lost on a SUCCESSFUL (2xx) submit
  anywhere in the evidence, that is a product defect and the fix moves to `FormPanelView`.
- **D4 Fix: budget per principal.** The limiter is keyed by session user, so the guard is too: attach a
  context-scoped counter (`attachContextApiCounter`, HEL-1830, in `e2e/support/`) to EVERY principal's context before
  its seeding and keep it through its afterAll cleanup; assert each principal's worst 60 s window
  <= `MAX_WINDOW_TARGET` with zero 429s. Redistribute the work so each principal fits: every page-driving test runs as
  its own fresh principal (no principal accumulates another test's page loads), with a shared seeding helper.
  Identity: the live-region test's principal OWNS the dashboard and form it submits to (it seeds its own), keeping the
  original owner-submit semantics (not the HEL-1784 non-owner path). The gap tests likewise each own what they view.
  The per-kind heights test keeps its editor-grantee measurer (it already measures as a grantee) on a dashboard owned
  by a seeding-only owner principal that drives no page (so the heights table stays comparable with earlier
  `heights-before/after.json` runs). Mark the
  `page.route`-fulfilled 400 submit uncharged in the counter. Assert the real submit's response is 2xx
  (`waitForResponse` registered before the click) before checking the status text, so a 429 names itself.
- **D5 Cleanup is complete, in budget and asserted.** The shared seeding helper returns everything it created
  (dashboard, pipeline, sources). Cleanup deletes all of it in dependency order: dashboard, then pipeline
  (`DELETE /api/pipelines/:id`, which removes its Outputs), then the sources. Every cleanup call runs inside its
  principal's guarded budget and is asserted to succeed (2xx), so any refused delete (429, 409 or other) fails loudly
  instead of leaking residue.
- **D6 No timeout changes.** No `toHaveText` timeout or `test.setTimeout` increase is part of the fix.
- **D7 Files.** Splitting the spec file is allowed; every file this change creates or grows stays under ~400 lines.

## Risks / Trade-offs

More principals add registration calls; negligible. The guard can fail if a future product change raises per-page-load
traffic; that failure names the request totals, which is the intent. Each dashboard load fetches each form's source
schema twice (4 fetches for 2 forms); out of scope here; the executor records it in `pr-notes.md` and the orchestrator raises it as follow-up triage.
