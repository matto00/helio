## Context

- Attempt-1 logs of the four failing jobs (orchestrator- and skeptic-verified; read with
  `gh api --allow-escape-sequences repos/matto00/helio/actions/jobs/<id>/logs`, since `gh run view --job` shows the
  passing rerun):
  - 151106880074 (after HEL-2104): `locator.count: Test timeout of 30000ms exceeded` at :34, via `openPalette` at :153.
  - 151119536361 (HEL-2110 PR): `page.evaluate: Test timeout ...` at :29 (the blur, before any Ctrl+K), via :153.
  - 151150939027 (after HEL-2107) and 151166880800 (after HEL-2112): `Test timeout of 30000ms exceeded.`, no call site.
  - All end at 30.5-31.1 s. Passing reruns of the same leg: 21.2 s and 24.7 s. The file's `evidence:` tests took
    15.7-17.1 s on failing attempt 1 vs 10.8-13.1 s on reruns: the leg ran ~35-45% slower when it failed.
- :153 is the last step of a long test (owner registers and seeds, a second context registers, grants, several
  navigations, two revokes, then the owner opens the palette), so it is where the clock happens to stop.
- `openPalette` (spec :28-38) blurs, then polls press Control+k + count `.command-palette[open]` (poll timeout 10 s).
  It does not wait for app boot; `gotoAndAwaitAppBoot` (`e2e/support/appBootWait.ts`, HEL-2111) exists. The shortcut is
  declared in `frontend/src/shared/chrome/shortcuts.ts` (`combo: { key: "k", mod: true }`).
- The file is `mode: "parallel"`; its four `evidence:` tests each register two users and run beside :76.
- Artifacts: each failing run has TWO `playwright-report-shard-10` / `playwright-json-shard-10` artifacts (attempt 1
  and the passing rerun, told apart only by `created_at`), plus `e2e-runner-shard-10` (runner sampler: host load).
- Other specs with an `openPalette` helper: `hel516-palette-quick-create`, `hel1634-logout-user-switch`,
  `hel519-recent-navigation`, `hel503-palette-global-resource-search`.

## Goals / Non-Goals

**Goals:** a probe-confirmed root cause with recorded evidence; a fix at that cause; the probe red before, green
after, red again on mutation; `--repeat-each=10 --workers=2` green; measured headroom against the 30 s budget.

**Non-Goals:** longer timeouts, retries, `test.slow()`, unrelated flake fixes, palette behaviour changes not required
by the cause.

## Decisions

1. **Diagnose from the attempt-1 artifacts, the whole test.** For each run, download the attempt-1 artifact of each
   name (select by matching `created_at` to the attempt-1 job's completion time, not by name) into the main
   checkout's `.concertino/scratch/HEL-2118/ci/`, plus `e2e-runner-shard-10`. For each trace record: the duration of
   every action from test start to timeout; the time left when :152 `goto("/")` began; how many Ctrl+K presses were
   dispatched and how long each press and count took; whether the app shell and palette host were mounted at each
   press (DOM snapshot, focused element, URL); request statuses (any 429), console errors; and host load from the
   runner sampler in the failing window. Candidate causes, each accepted or rejected in `root-cause.md`:
   - **H0 budget exhaustion on a slow leg**: few or no presses dispatched, earlier steps inflated in proportion to the
     leg slowdown. Prior evidence: the durations above.
   - **Palette defect** (boot race, focus swallow, unmounted palette, 429): several presses dispatched with real time
     left and the app booted, each counting 0.
   - Leg-10 neighbour state.
   These discriminating rules are fixed now, before reading the traces.
2. **Reproduce locally before fixing.** The probe must reproduce the cause identified in (1) with the trace's failure
   signature. For H0: a >30 s overrun of the unfixed test under a stated CPU-throttle (CDP
   `Emulation.setCPUThrottlingRate`) or parallel-load factor matching the measured ~1.35-1.45x slowdown. For a palette
   cause: presses dispatched with time left and count 0. An arbitrary forcing that merely produces a timeout does not
   qualify. Commit the red run as `.txt` before the fix (C12). Before the fix also run `--repeat-each=10 --workers=2`
   on the unfixed spec, plain and under the probe's load, saved as `.txt`; a green plain run is recorded as a
   regression guard, not as proof.
3. **Fix the cause, conditionally.**
   - **H0 confirmed:** shrink the test's own work so it fits the existing 30 s budget with measured headroom under
     the reproduced load, keeping every assertion: for example split :76 at the grantee/owner seam into independent
     tests, or drop redundant navigation/registration. A change whose only effect is to shave incidental time (a boot
     wait included) does not count unless the measurement shows it removes the overrun.
   - **Palette cause confirmed:** if test-side (key press before the listener attaches), wait on the app's real
     readiness signal (`gotoAndAwaitAppBoot` or equivalent) and assert after a single press, not a loop under a longer
     timeout; if app-side, fix the app with a unit test and flag a design re-gate if user-visible behaviour changes;
     if a 429, give the users their own budget (HEL-2109 pattern).
   The chosen fix and why the alternatives were rejected go in `root-cause.md`.
4. **Measure the fix.** After the fix, record each affected test's duration under the probe's load (max and p90 over
   the repeats) against the 30 s budget, plus the plain `--repeat-each=10 --workers=2` run.
5. **Sibling specs.** If H0: list the four other `openPalette` specs' durations against budget, unchanged. If a shared
   palette cause: fix them only through one shared helper in `e2e/support/`. No file may exceed ~400 lines.

## Risks / Trade-offs

- The traces may not be conclusive. If neither H0 nor a palette cause is supported, escalate. A fix may not ship on H0
  unless the press count and the time left can be extracted from at least one trace.
- Splitting the test adds registrations (and leg time) but each part gets its own budget; measured, not assumed.
- Probe load (CPU throttle or a load generator) must be stopped by exact PID before hand-back. Lane DB and lane ports
  only.

## Planner Notes

- Self-approved: test-only change expected; `skip_specs: true`; no new dependency, API or migration.
- Design gate round 1 (skeptic-design-1.md) REFUTE: premise corrected, H0 added, whole-test trace reading,
  attempt-1 artifact selection, conditional fix, stronger proof gates, escalation trigger. Standing constraint C1
  promoted from it.
