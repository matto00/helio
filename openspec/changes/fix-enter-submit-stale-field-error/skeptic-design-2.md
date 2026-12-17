## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 4c6120fdb31ef336a3bb71705ad540c90bea5022. The planning artifacts are untracked files in the change dir.
I judged them cold against the code. I read the round-1 report only to check its change requests, not as evidence.

### What I verified (with evidence)

- **H1 is consistent with the code.** I re-derived it myself:
  - `FormPanelView.tsx:193` `values.markAllTouched()` runs on every attempt.
  - The success branch is `:209-217`: `setStatusText("The row was added.")`, `setExternalErrors({})`, `values.reset()`,
    then `requestFocus("button")`.
  - `useFormPanelValues.ts:152-155` `reset()` sets values to the seed and `touched` to `{}`.
  - The effect at `FormPanelView.tsx:153-165` calls `submitButtonRef.current?.focus()` after commit. Its deps include
    `values.errors`, which is a new object on every render, so the effect runs on every render.
  - `MultiFieldFormBody.tsx:60` wires `onBlur={() => values.touch(...)}` through `FormFieldControl.tsx:115` onto a
    wrapping `<div onBlur>`, which receives bubbling focusout.
  - `useFormPanelValues.ts:128-135` validates a touched field against its current, now empty, value, which gives
    "Note is required".
  - The submit button uses `aria-disabled`, not native `disabled` (`MultiFieldFormBody.tsx:82-87`), so with Enter, focus
    stays in the input for the whole request.
  - With a click, focus is already on the button, so no focusout fires.
  - The mechanism is deterministic, and it is still only a hypothesis. The plan treats it that way: D2, task 2.1.
- **Round-1 CR1 is resolved.**
  - D1(a) and task 1.1 now say exactly how the test submits: `input.focus()`, an assert that the input is active,
    `fireEvent.change`, then `fireEvent.submit(form)` with focus still in the input.
  - D1(a) and task 1.1 state that user-event is not installed.
  - I confirmed this: `git grep user-event -- package.json frontend/package.json` returns nothing.
    `frontend/package.json` has only `@testing-library/{dom,jest-dom,react}` and React `^19.3.1`.
  - The keyDown fallback is gone.
- **Round-1 CR2 is resolved.**
  - D5 and Standing Constraint C1 define a valid red: the runner output must show "The row was added." was reached and
    the test then fails on the field-error assertion. A timeout or a missing status does not count.
  - Task 3.3 applies C1 to the mutation check.
- **The round-1 non-blocking notes are addressed.**
  - D6 asserts only the row count for two quick Enters and route-delays the request, so the pending guard really runs.
  - D7 fixes the probe as a click-versus-Enter comparison: click green, Enter red. Focus location is the only variable
    that differs, and it is the variable H1 names.
  - Task 1.4 and D7 agree: the executor returns NOT-REPRODUCED and the orchestrator raises the escalation.
- **The D3 fix is sound under React 19.**
  - Focusing the button synchronously in the post-`await` success branch dispatches focusout at once. The `touch()`
    update gets a discrete (sync) lane.
  - The `setValues(seed)` and `setTouched({})` that follow get the default lane.
  - The sync-lane render applies `touched.note=true` while the value is still filled, so no error shows. The
    default-lane render rebases the `touched` queue in insertion order (touch, then `{}`), which leaves `{}`.
  - No frame shows the error.
  - A later effect-driven `.focus()` on the already-focused button is a no-op. With `resetOnSuccess: false`, the touched
    field keeps its value, so it also shows no error.
- **Reproduce-first and the stop path are present and binding.**
  - D1 requires a jest repro plus the running app at 390x844 and 1280x800, light and dark, with dataset rows checked
    through the API.
  - The widened attempt covers StrictMode, a throttled network and a mobile Enter.
  - If nothing reproduces, there is no code and the lane escalates, recommending close-not-reproducible (D1, D7, task 1.4).
  - D2 sends the design back to this gate if the probe points away from H1.
- **The spec delta is valid.**
  - Its MODIFIED header matches the live spec exactly (`openspec/specs/form-panel-submit/spec.md:227`).
  - Both existing scenarios, "Default resets" and "Opt-out keeps values", are kept word for word.
  - The three new scenarios are testable.
- **Every AC is covered.**

  | AC | Covered by |
  | --- | --- |
  | Reproduced or shown not to reproduce | Tasks 1.1–1.4 |
  | A red-first test | C1 and tasks 1.3, 3.3 |
  | A successful submit never shows a field error | Scenario "Enter submit leaves no field error" and task 3.1 |
  | A failed validation never adds a row | Scenario "Enter on an invalid form adds no row", task 3.1 and the e2e row count |

- **The fixture premise holds.** `e2e/hel1087-form-submit-path.spec.ts:61` seeds a required `text` field labelled
  "Note". The per-test-user `isolate` option exists (`e2e/support/auth.ts:38,90`). The hel1087 and hel1090 specs that
  task 3.4 names exist.
- **File sizes are as claimed.** `FormPanelView.tsx` is 295 lines, `useFormPanelValues.ts` is 195 and
  `FormPanelView.test.tsx` is 311 (`wc -l`). A new test file avoids pushing the existing one past ~400 lines.
- **Scope matches the ticket.** The change is frontend only, with no schema, migration or new dependency. The non-goals
  (the compact counter, when an error first shows, server validation) are reasonable.

### Verdict: CONFIRM

### Non-blocking notes

- **Round 1 cited wrong lines.** `skeptic-design-1.md` cites `useFormPanelValues.ts:245-248` and `:221-228`, but the
  file is 195 lines. The real lines are `:152-155` and `:128-135`. The substance of its claims is correct. Do not use
  those line numbers.
- **jsdom focus fidelity is a real risk.** The design names it.
  - If the jest test cannot reproduce but the browser does, the red evidence must come from the Playwright runner
    (written by the runner, per C1). A jsdom green alone must not be read as not-reproducible.
  - In jsdom, the click-path test should focus the button explicitly before submitting. jsdom's `fireEvent.click` does
    not move focus, so without that the comparison is not like-for-like.
- **D4 and task 3.2 word the e2e theme matrix slightly differently.** Both mean: 390 in both themes, 1280 in one theme.
  That is fine.
