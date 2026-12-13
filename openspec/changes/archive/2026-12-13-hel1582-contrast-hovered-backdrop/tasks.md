## Standing Constraints

## 1. Probes and red run

- [x] 1.1 Probe (D3/D4) on unmodified code: for each of the 12 controls in both themes, in the hover state, record the shared `readBackdrop` resolved flag and the control's `matches(":hover")`; save to the change dir as `probe-before.txt`. Stop and report to the orchestrator if any reads unresolved with a changed background or is not hovered.
- [x] 1.2 Add only the D5 hovered-ancestor case to the unmodified spec; run the full spec file; save output as `red-run.txt` (verify the D5 assertion is the failure, verdict `pass` at rest) and commit it before any measurement change.

## 2. Fix

- [x] 2.1 Replace the inline backdrop walker with the shared `readBackdrop` and read it inside the state loop after settle, before reset (D1/D2); unresolved and not-hovered fail naming the control (D3/D4). Verify: full spec file green, output saved as `green-run.txt` with the before/after ratio tables.
- [x] 2.2 `openPipeline` uses `gotoAndAwaitAppBoot` (D7). Verify: this spec, the sheet-motion-and-probes sibling and two other `openPipeline` callers pass; output saved as `boot-wait-runs.txt`.
- [x] 2.3 Fix any real finding in app CSS (D8), confirmed in both themes; list each in `findings.md` (or "none"). Result: none (0 of 72 ratios/verdicts changed; see green-run.txt).
- [x] 2.4 Keep every touched file under ~400 lines (D9). Verify with `wc -l`.

## 3. Mutation and gates

- [x] 3.1 Mutation (D6): move the `readBackdrop` call back before the loop, run the full spec, confirm the D5 assertion goes red naming the control; revert; save as `mutation-run.txt`.
- [x] 3.2 Lint, typecheck and format for the touched files pass (`npm run lint`, `npm run typecheck`, `npm run format:check`); commit.
