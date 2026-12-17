## Standing Constraints

- [C1] A red (and a mutation red) counts only when the runner-written output shows "The row was added." was reached and the test then fails on the field-error assertion; a timeout or any other failure is not a reproduction.

### Reproduce

- [x] 1.1 Write `FormPanelView.enterSubmit.test.tsx` (input.focus(), assert active, fireEvent.change, fireEvent.submit with focus in the input) and run it red; save runner-written output
- [x] 1.2 Reproduce in the running app (Playwright MCP) at 390x844 and 1280x800, light and dark: filled Note + Enter, empty Note + Enter, two quick Enters; check dataset rows via API
- [x] 1.3 Record results in `repro.md` with evidence paths; commit red evidence before any implementation code
- [x] 1.4 If nothing reproduces after the widened attempt (StrictMode, slow network, mobile Enter), stop, write no product code, and return NOT-REPRODUCED to the orchestrator (it raises the escalation) (n/a: reproduced)

### Frontend

- [x] 2.1 Probe the root cause with a click-versus-Enter comparison (click green, Enter red) and record it in `repro.md`
- [x] 2.2 Fix the confirmed root cause in `FormPanelView.tsx` (design D3), keeping every file under ~400 lines

### Tests

- [x] 3.1 Complete the jest file: Enter success shows no error; a field left after success shows its error; Enter on invalid form sends nothing; click submit unchanged
- [x] 3.2 Add `e2e/hel1880-form-enter-submit.spec.ts` (390 and 1280, both themes at 390, per-test user, row counts via API; two quick Enters asserts row count only, with the submit route delayed)
- [x] 3.3 Mutation check: revert the fix, confirm the new tests fail per C1, restore
- [x] 3.4 Run the full form jest folder, lint, typecheck, format check, and the new e2e spec plus hel1087/hel1090 form e2e specs
