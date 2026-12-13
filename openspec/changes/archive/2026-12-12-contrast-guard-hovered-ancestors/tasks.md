## Standing Constraints

## 1. Baseline

### Tests

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci`; verify it exits 0
- [x] 1.2 Run all five guard specs on unmodified code with `HEL_GUARD_LOG_RATIOS=1` (servers via start-servers.sh with lane DATABASE_URL exported in the same command); save per-cell counts to scratch as the baseline
- [x] 1.3 Probe (D1) that under the existing hover path the candidate and its row ancestor both match `:hover`; record the output as evidence

## 2. Red fixture

### Tests

- [x] 2.1 Write `e2e/state-surface-contrast-guard-hovered-ancestor.spec.ts` per design D3 (real `probeView`, setContent fixture); verify it is in the default project via `--list`
- [x] 2.2 Run it on unmodified guard code; verify the wash-cell assertion fails and the visible-hover cell passes; commit the red output as .txt before any guard edit

## 3. Guard fix

### Tests

- [x] 3.1 Move the backdrop read into the forced-state block (design D2) in `e2e/support/state-surface-contrast-guard/probe.ts`; verify the fixture spec passes
- [x] 3.2 Mutation: restore the pre-loop backdrop read, run the fixture spec, verify it goes red naming the wash cell; revert and record both runs
- [x] 3.3 Run `npm run check:state-contrast:selftest`, `npm run check:e2e-types`, lint, typecheck and prettier for the touched files; verify all pass

## 4. Coverage

### Frontend

- [x] 4.1 Re-run all five guard specs with `HEL_GUARD_LOG_RATIOS=1`; diff counts against 1.2; list every new fail/unresolved (more than 5 surfaces: stop and report)
- [x] 4.2 Fix each new real failure in app CSS so the hover is visible against its hovered ancestor; confirm each in the running app in both themes (screenshots in evidence)

### Tests

- [x] 4.3 Re-run all five guard specs and the fixture spec after the fixes; verify all green
