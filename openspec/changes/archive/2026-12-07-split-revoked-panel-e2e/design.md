## Context

`e2e/hel1863-revoked-creator-output-panel.spec.ts` has one test (line 47) that, inside a single 30 s budget:

1. registers three users (owner, editor, viewer) over the API, creates a dashboard, two grants, the editor's
   static source, pipeline, Output, a real run polled until it has rows, a panel and a share token;
2. checks the share rows route serves 1 row, then revokes the editor;
3. owner page: goto, four assertions, a computed-cursor check, then a light/dark loop (reload + screenshot each);
4. owner at 390x844: reload, delete-confirm, a 0.25 px `elementFromPoint` bisection over each of two buttons;
5. viewer page: goto, three assertions;
6. share page: goto, three assertions, viewport change, light/dark loop (reload + screenshot each), request
   capture, and a final rows check returning 0.

It runs ~26.5 s on a green CI leg (e2e (6)) and timed out 5 times on 2026-12-06/07, at different steps
(a share-page reload; a `toBeVisible`). Different failure points with a near-budget green time point at
accumulated cost, not one hung step. That is a hypothesis until measured.

## Goals / Non-Goals

Goals: every resulting test well inside 30 s on CI and under local contention; every assertion and screenshot
kept; time attributed per step before restructuring.

Non-goals: product changes (unless a product-caused slow step is found: then STOP and report), raising the
global timeout, changing sharding.

## Decisions

### D1. Measure first (red evidence)

Instrument the CURRENT test with per-step timestamps (a temporary `console.log` timeline, not committed in the
final spec unless kept as an opt-in env-gated helper) and record:
- CI: per-step attribution from the failing and green runs' Playwright output/traces where available
  (`gh run view --log`, artifacts), read-only.
- Local, HEL-1850's condition (i): Playwright `--workers=2` plus two `nice -n 19` busy loops, CPUs pinned
  with `taskset` (e.g. CPUs 0-1), full spec file, `nice -n 19`; record the exact load command and PIDs, kill
  them by exact PID. Also an unloaded baseline.
The red evidence is the per-step timeline of the existing test under contention showing total time at or
over budget (or the largest share of it), committed as `.txt` before the restructuring.

STOP condition: if one step is dominated by a product route (panel list, share route, pipeline run latency
beyond the poll itself, page boot), report it as a product finding with the timeline; do not tune around it.

### D2. Split per audience over one shared seeded fixture

Preferred shape, to be confirmed by D1's numbers:
- One `test.describe` with `test.describe.configure({ mode: "serial" })` and a `beforeAll` that does the
  API seeding (step 1-2, including the "live share rows = 1" check and the revoke). A `beforeAll` has its own
  timeout budget, so seeding no longer eats a test's budget; the executor sets an explicit `beforeAll`
  timeout only if the measured seed time needs it, justified by the numbers.
- Tests (each with its own 30 s budget):
  1. owner: access removed + actions + heading + computed cursor, light and dark (reload + screenshot each);
  2. owner phone: 390x844 delete-confirm hit regions;
  3. viewer: same state, no actions;
  4. share-link holder: title-only "Unavailable", no access text, light and dark, no panel data request,
     and the final rows route returns 0.
- Contexts created in `beforeAll` are closed in `afterAll`. Users stay deleted by exact id in global
  teardown as today (verify how `registerUser` records ids).
- Serial mode is needed so the shared fixture is seeded once per file in one worker; verify the Playwright
  config's `fullyParallel` and how the e2e legs shard (a serial group must stay on one shard).
Alternative considered: fully independent tests each seeding their own fixture. Rejected unless D1 shows
seeding is cheap: it multiplies the seed (3 registrations + a pipeline run) by four and adds CI time.

Outcome (evidence-after-split.txt): serial mode is used so a failed test skips the rest instead of a fresh worker
re-running the seed (`fullyParallel: false` already keeps the file on one worker). A page per test (no shared pages): the
phone test boots once at 390x844 in dark via an init script. The share listener is attached before the first goto. The
`beforeAll` slot is set to 45 s (the poll's 30 s bound plus headroom, measured seed ~1.6 s) so the poll's named failure surfaces.

### D3. Remove avoidable waits only where measured

E.g. setting the theme before the first navigation (`addInitScript` / `localStorage` before goto) instead of
goto + reload, only if it keeps the same evidence (each theme's screenshot and `data-theme` assertion) and D1
shows reloads are a material share. No assertion is weakened; no timeout is raised without a measured reason.

### D4. Proof the split keeps its guarantees (mutations)

For each split test, a mutation that breaks its guarantee must turn it red, e.g.: owner test fails if the
"Delete the panel or bind it" line is expected absent; viewer test fails if the actions button were rendered
(assert count flipped); share test fails if a panel data request is recorded. Mutations are applied to the
test or (preferably) a temporary product revert in a detached scratch worktree, run, recorded, reverted.

### D5. File length

The spec is 233 lines; the split must stay under ~400 lines (split a support helper out if it grows past).

## Risks / Trade-offs

- Serial mode: a failure in one audience test skips the later ones in that run. Acceptable: each test still
  reports its own failure; independent retries cover flakes.
- `beforeAll` failure attributes to all tests; the seed's own assertions remain and name the failing route.
- Local contention is an analogue of CI's saturated 4-vCPU runner, not a replica; CI numbers on the PR are
  the final measurement (AC3).
