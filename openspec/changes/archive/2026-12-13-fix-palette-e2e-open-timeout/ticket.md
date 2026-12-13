# HEL-2118: Fix the hel2094 shared-pipelines palette e2e that times out waiting for the palette to open

## Description

`e2e/hel2094-shared-pipelines-palette-recents.spec.ts:76` ("a viewer and an editor grantee find and revisit shared
pipelines; a revoke drops them from Recent and search") timed out 4 times on 2026-12-13: on main after HEL-2104, after
HEL-2107 and after HEL-2112, and on HEL-2110's PR. It passed each time on a rerun.

Each failure is the 30 s test timeout inside `openPalette` (spec line ~153): the helper presses Ctrl+K in a poll and
never sees `.command-palette[open]`. It always failed on e2e leg 10.

## Acceptance criteria

- Find the root cause before changing anything (for example the key press landing before the page is ready, focus
  inside an element that swallows Ctrl+K, or a rate-limit 429 from a shared test user). Record the evidence.
- Fix the cause, not the symptom: no longer timeouts or blind retries.
- The spec passes `--repeat-each=10` with 2 workers, and a probe that reproduces the old failure is red before the fix.

## Driver brief (claims to verify, not facts)

- CI evidence: run 49122536804 job 151106880074 (after HEL-2104), 49136364511 job 151150939027 (after HEL-2107),
  49141381126 job 151166880800 (after HEL-2112), 49126554625 job 151119536361 (HEL-2110 PR). Attempt-1 logs via
  `gh api --allow-escape-sequences repos/matto00/helio/actions/jobs/<id>/logs` (`gh run view --job` shows the passing
  rerun); `playwright-report-shard-10` artifacts are unexpired as of 2026-12-13 and hold the trace.
- Orchestrator-verified from job 151106880074's attempt-1 log: the failing call is `openPalette` at spec :153 (the
  OWNER's `page` after `page.goto("/")`, after the grantee context closed), error `locator.count: Test timeout of
  30000ms exceeded` at :34.
- Candidate causes to test, not assume: key press before the keydown listener attaches (the spec does not use
  `gotoAndAwaitAppBoot`, HEL-2111); focus inside an element that swallows Ctrl+K; a 429 for a shared user (120 req/min);
  a route where the palette is not mounted; leg-10 neighbours leaving state.
- If other specs share `openPalette`'s pattern, list them in the final report.
- Merge main before the final gate. Coordinate with HEL-2049 (e2e/support/db.cjs) and HEL-2117 (frontend services).
