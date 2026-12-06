## Why

HEL-1850 showed that an e2e spec which navigates with `page.goto(..., { waitUntil: "commit" })` and then asserts first render with the default 5 s expect timeout spends that 5 s on app boot: under CPU contention the Vite dev module graph loads 4-5 s after commit, so the window runs out and the spec flakes on main. Other specs that navigate with `waitUntil: "commit"` may share that weakness. Separately, `hel1763-output-editor-preview-scroll:158` flaked on main (run 47578386499) with a mechanism nobody has checked, and the driver names a second new main flake, `hel1631-draft-mode-server-step-and-navigation:48` (run 47593711850), as a related candidate. Each main flake costs every lane a rerun.

## What Changes

- Audit every e2e spec (and helper) that navigates with `waitUntil: "commit"`, and list for each whether it asserts first render inside the default 5 s window from commit (the weakness) or already waits on a bounded precondition.
- For each spec that has the weakness AND can be shown red under a named contention condition: apply the HEL-1850 pattern (a bounded wait on the app's precondition request, registered before `goto`, with a message naming what was late; the timeline recorder where it helps), keeping the spec's own guarantee and the asserted check's own 5 s window. A spec that cannot be shown red is listed with that result and left unchanged.
- Probe `hel1763-output-editor-preview-scroll:158` before changing anything, and record its root cause with evidence whether or not it matches HEL-1850's; fix at that cause at the same evidence bar.
- Probe `hel1631-draft-mode-server-step-and-navigation:48`'s stray saved-step preview request: decide with evidence whether it is a test race or a product race. A test race is fixed here at the same evidence bar; a product race is fixed here only if small and proven by a red-first unit test, else reported for the driver.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

(none expected: test-only change. If the hel1631 probe names product code and a product fix lands here, a delta for the owning capability is added.)

## Impact

- `e2e/hel1562-landing-page.spec.ts`, `e2e/hel1634-logout-user-switch.spec.ts`, `e2e/hel1678-home-large-font.spec.ts`, `e2e/hel1724-panel-stack-ready.spec.ts`, `e2e/support/hel1665-home-phone-stability.ts` (audit; changed only where shown red).
- `e2e/hel1763-output-editor-preview-scroll.spec.ts`, possibly its helpers.
- `e2e/hel1631-draft-mode-server-step-and-navigation.spec.ts` / `e2e/support/hel1631-draft-mode.ts`; possibly `frontend/src/features/pipelines/**` if the probe names a product race.
- Possibly a shared boot-wait helper under `e2e/support/` generalising `homeLoadProbe.ts`'s wait.
- Committed evidence `.txt` files in this change directory. No API, schema, or migration changes.
