## Standing Constraints

## 1. Reproduce

### Frontend

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci`; create lane DB helio_hel2063; start servers via start-servers.sh with DATABASE_URL exported in the same command; verify /health
- [x] 1.2 Measure the launcher at 375/390/768 px both themes and /chat at 390 px per design.md D1; write measurements.md naming the overflowing element; verify the clip exists on main (else escalate)

## 2. Tests (red first)

### Tests

- [x] 2.1 Write e2e/hel2063-quick-launcher-send-fit.spec.ts per design.md D3/D4; run it on unchanged CSS and verify it fails at 390 px; commit the red output as a .txt with the spec
- [x] 2.1a Parameterise the launcher containment test over 375 and 768 px too if it stays fast, else record those widths in measurements.md; label the 1280 px row test and any /chat test that passes on main as guards; for /chat assert against the nearest clipping ancestor plus the viewport
- [x] 2.2 Mutation: verify each assertion (containment, elementFromPoint, 44 px, desktop same-row) can fail by a targeted CSS mutation; record in measurements.md (all four assertions mutated and shown red; see measurements.md)

## 3. Fix

### Frontend

- [x] 3.1 Apply the D2 fix at the measured cause using tokens only; verify the e2e spec passes in both themes at 390 px and the 1280 px row test passes
- [x] 3.2 Re-run the e2e spec with the fix reverted and verify it goes red again; restore the fix (the red run on main is the same CSS)
- [x] 3.3 Screenshot launcher at 390 px and 1280 px in both themes into .concertino/runs/HEL-2063/evidence/
- [x] 3.4 Run lint, typecheck, format:check and the assistant ui jest files (MessageComposer, ModelPicker, QuickLauncherOverlay) and verify all pass; stop servers with stop-servers.sh
