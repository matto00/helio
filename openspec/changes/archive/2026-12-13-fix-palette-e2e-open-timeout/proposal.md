## Why

`e2e/hel2094-shared-pipelines-palette-recents.spec.ts:76` hit its 30 s test timeout four times on 2026-12-13 (main
after HEL-2104, HEL-2107, HEL-2112; HEL-2110's PR), always on e2e leg 10. The attempt-1 logs differ: one stops at
`locator.count` inside `openPalette`'s poll (:34, via :153), one at the blur `page.evaluate` (:29, via :153, before
any Ctrl+K press), and two print no call site. All four end at 30.5-31.1 s; the passing reruns took 21.2 and 24.7 s,
and the leg ran ~35-45% slower on the failing attempts. So "the palette never opens" is one hypothesis, not a fact;
budget exhaustion on a slow leg is another. Each rerun passed. A flaky red on main costs every lane a rerun and hides
real failures.

## What Changes

- Establish the root cause from the CI traces and a local probe that reproduces the failure red before any fix
  (Iron Law: no fix without a probe-confirmed root cause).
- Fix that cause in the spec (or, if the probe shows the app drops a valid Ctrl+K, in the app's shortcut wiring), so
  the palette opens deterministically. No longer timeouts, no blind retries.
- Keep the probe as committed evidence (red before, green after) and prove the spec with `--repeat-each=10`, 2 workers.
- List other specs that share the same `openPalette` pattern and the same cause in the final report.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-reliability change; no requirement changes (`skip_specs: true`). If the root cause is an app defect that
changes user-visible behaviour, this section is revised and the design gate re-run.

## Impact

- `e2e/hel2094-shared-pipelines-palette-recents.spec.ts` (expected), possibly a shared e2e helper
  (`e2e/support/appBootWait.ts`) or the palette shortcut wiring (`frontend/src/shared/chrome/shortcuts.ts` and its
  listener) if the probe implicates them.
- Evidence under `openspec/changes/fix-palette-e2e-open-timeout/` and `.concertino/runs/HEL-2118/evidence/`.

## Non-goals

- Raising any timeout, adding retries, or marking the test slow/skipped.
- Fixing other flaky specs (listed only, unless they share this exact cause and helper).
- Changing palette behaviour beyond what the root cause requires.
