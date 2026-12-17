## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 4c6120fdb31ef336a3bb71705ad540c90bea5022 (planning artifacts are untracked files in the change dir).

### What I verified (with evidence)

- **H1 holds against the code, step by step.**
  - `FormPanelView.tsx:193` `values.markAllTouched()` runs on every attempt, so during the request the field is touched
    but filled (no error).
  - Success branch `FormPanelView.tsx:209-217`: `setStatusText("The row was added.")`, `setExternalErrors({})`,
    `values.reset()` (`useFormPanelValues.ts:245-248`: values back to seed, `touched` to `{}`), then
    `requestFocus("button")` (`:82-85`), which the effect at `:153-165` acts on after the reset commits.
  - `MultiFieldFormBody.tsx:60` passes `onBlur={() => values.touch(field.sourceField)}`, and `FormFieldControl.tsx:115`
    puts it on a wrapping `<div onBlur>` (React `focusout`, which bubbles).
  - `useFormPanelValues.ts:221-228`: a touched field gets `validateFieldValue` on its current (now empty) value, which
    gives "Note is required".
  - The submit button uses `aria-disabled`, not native `disabled` (`MultiFieldFormBody.tsx:82-87`). So with Enter, focus
    stays in the input for the whole request. The effect's `submitButtonRef.current?.focus()` then moves focus out of the
    reset input, and that re-touches it. With a click, focus is already on the button, so `.focus()` is a no-op and no
    focusout fires. That fits "only after Enter", and it fits a mobile keyboard "Go" at 390px.
  - Existing coverage misses this. The jest tests submit with `fireEvent.submit(form)` and never focus the input. The
    HEL-1090 keyboard e2e (`e2e/hel1090-form-panel-assembled-a11y-keyboard-focus.spec.ts:119-127`) presses Enter with
    focus already on the Submit button.
  - My view: H1 is the likely cause and looks deterministic, not timing-dependent. It still has to be reproduced, as the
    plan says.
- **D3 works, given React 19 batching** (`frontend/package.json`: react/react-dom ^19.3.1).
  - Calling `submitButtonRef.current.focus()` synchronously in the post-`await` success branch dispatches focusout
    synchronously. The resulting `touch()` update is queued at discrete priority. It is not flushed inside the call,
    because `needsStateRestore` is only set by change events.
  - The later `setTouched({})` from `reset()` is queued after it on the same hook queue. React applies the updates in
    insertion order across lanes, so the final `touched` is `{}`.
  - If the discrete-lane render did commit first, it would see `touched.note = true` with the values still filled, so
    there would be no error frame either.
  - A later effect-driven `.focus()` on the already-focused button fires no focusout. D3 holds with or without the
    leftover `requestFocus("button")`.
- **The "Note" field matches the report.** `e2e/hel1087-form-submit-path.spec.ts:61` has a `text` control
  (`<input>`, so Enter submits natively) labelled "Note", `required: true`.
- **The spec delta's MODIFIED header matches the live spec** (`openspec/specs/form-panel-submit/spec.md:227`). It keeps
  both existing scenarios and adds three testable ones. Every AC maps to a scenario or a task:
  - repro → 1.1–1.4;
  - "successful submit never shows a field error" → scenario 3;
  - "failed validation never adds a row" → scenario 5 plus the e2e row count.
- **Reproduce-first and the stop path are present.** D1 and task 1.4 give the widened attempt (StrictMode, slow network,
  mobile Enter), then no code and an escalation recommending close-not-reproducible. D2 probes before the fix and sends
  the design back to the gate if the probe points elsewhere.
- **A factual premise of the plan is false.** `@testing-library/user-event` is **not** a dependency:
  - `git grep user-event -- package.json frontend/package.json` returns nothing;
  - `frontend/node_modules/@testing-library/` has only `dom`, `jest-dom` and `react`;
  - `PanelCardHeader.refreshFullscreen.test.tsx:203-204` says so in a comment.

  D1(a) is written around user-event. The planner-note fallback ("`fireEvent.keyDown`+`focus` sequences") does **not**
  submit a form in jsdom, because jsdom does not perform implicit submission on a synthetic Enter keydown. See CR1.

### Verdict: REFUTE

### Change Requests

1. **D1(a) / Planner Notes / task 1.1: say exactly how the jest test reproduces an Enter submit, with no user-event.**
   - **Problem.** `@testing-library/user-event` is absent (evidence above). The fallback as written,
     `fireEvent.keyDown` + `focus`, never fires `submit` in jsdom.
   - **Why it matters.** A test built that way cannot reach the success branch. It would either fail red for the wrong
     reason (a timeout waiting for "The row was added."), or be read as "jsdom does not reproduce". That is
     evidence-shaped non-evidence on the exact path that decides close-not-reproducible.
   - **Revision.**
     - Replace the user-event wording and the keyDown fallback with the mechanism that matches a browser Enter: focus the
       Note input (`input.focus()`, then assert `document.activeElement` is the input), fill it with `fireEvent.change`,
       then `fireEvent.submit(form)` while focus stays in the input, and resolve the mocked `submitFormPanel`.
     - State that adding user-event is out of scope.
2. **D1/D5 / task 1.1: define what counts as a valid red.**
   - The committed red output must show the test reaching the success status ("The row was added." in the polite region).
   - It must then fail **only** on the "no field error" / "Note is required" assertion. A timeout, or a failure before
     the success status, is not a reproduction.
   - Add the same rule to task 3.3's mutation check: reverting D3 must fail on that same assertion.

### Non-blocking notes

- D4 "one row after two quick Enters": against a fast local backend the second Enter can land after the reset. Then it
  correctly runs client validation on the empty form and shows "Note is required" plus an alert. That is legitimate, not
  this bug. Assert only the row count, exactly 1, for that case. Do not assert "no field error" there. Also, this does
  not really exercise the `pending` guard unless the network is throttled. Either throttle it or don't label it as a
  pending-guard proof.
- D2's probe idea "error absent before the focus move and present after" is hard to see in jsdom: the effect runs in the
  same act flush as the commit. A clearer probe is a jest test with focus in the input, plus a spy or console probe on
  `touch` that shows the call comes from the post-success focusout. Alternatively, compare the click path (focus on the
  button first: no error) with the Enter path (error).
- tasks.md has an empty "## Standing Constraints" heading. Task 1.4 says "report NOT-REPRODUCED to the orchestrator",
  while D1 says "escalate with `--raise-only`". Both mean the same thing, because the orchestrator escalates, but the
  executor should not emit an escalation itself. One consistent sentence would help.
