## Context

`FormPanelView.handleSubmit` (frontend/src/features/panels/ui/form/FormPanelView.tsx) on success: sets the status
"The row was added.", clears external errors, calls `values.reset()` (values to seed, `touched` to `{}`), then
`requestFocus("button")`. The focus move is deferred to an effect that runs after the reset commits.
`MultiFieldFormBody` passes `onBlur={() => values.touch(field.sourceField)}`, which `FormFieldControl` puts on a
wrapping `<div>` (React `onBlur` = bubbling `focusout`). `useFormPanelValues` computes a field's error only when it is
touched; for an empty required field that is "<label> is required" (`formFieldValidation.ts`).

Hypothesis H1 (unconfirmed): with Enter, focus stays in the input through the request. After the reset commits, the
effect focuses the submit button, the input fires `focusout`, `touch()` marks the now-empty field touched, and the
error appears next to the success status. With a mouse click the input blurs on mousedown, before the submit, so the
later reset clears that touch and nothing re-touches it.

Existing jest tests submit with `fireEvent.submit(form)` and never put focus in the input, so they cannot see H1.
The HEL-1087 e2e seeds a form with a required `note` field labelled "Note", which matches the reported text.

## Goals / Non-Goals

**Goals:** reproduce with runner-written evidence; confirm or refute H1 with a probe; fix the confirmed root cause;
prove that a successful submit (Enter or click) shows no field error and an Enter on an invalid form adds no row.

**Non-Goals:** the compact counter path; changing when an error first appears; server validation.

## Decisions

D1. Reproduce before building (systematic-debugging law). Order: (a) a jest test (no `@testing-library/user-event`:
it is not installed, and `fireEvent.keyDown` Enter never submits a form in jsdom) that does `input.focus()`, asserts
the input is `document.activeElement`, `fireEvent.change` to fill it, then `fireEvent.submit(form)` with focus still
in the input (what a browser does on Enter), awaits the success status, and asserts no "Note is required";
(b) the running app via Playwright MCP at 390x844 and 1280x800, light and dark, for: filled Note + Enter; empty Note
+ Enter; two quick Enters; checking the dataset rows through the API after each. Each result (seen / not seen) is
recorded in `repro.md` in the change dir with the runner's own output files committed as `.txt`/`.json`.
If neither reproduces after a widened attempt (dev StrictMode, throttled network, a tap then the mobile keyboard
Enter at 390px), stop: no code; escalate with `--raise-only`, recommending close-not-reproducible.

D2. Probe H1 before fixing. Confirm the touch comes from the post-success `focusout` (e.g. assert in the red test
that the error is absent before the focus move and present after; or a temporary console probe), not from a second
`handleSubmit` validating the reset form. If the probe points elsewhere, the fix follows the probe and this design is
revised before code (orchestrator re-runs the design gate).

D3. Fix, if H1 is confirmed: move focus to the submit button synchronously in the success branch, before
`values.reset()`, instead of through the deferred effect for that path. The input's `focusout` then touches a field
that still holds its value (no error), and the reset that follows in the same batch clears `touched`. Keep
`requestFocus("button")` semantics for the other paths. Alternatives considered:
- A "suppress the next touch" flag set by `reset()`: hidden coupling, and wrong if the next blur is a real leave.
- Touch only dirty fields: changes the D5 rule (tabbing through an empty required field must still show its error).
The executor may pick a different minimal fix only if it states why D3 fails, keeping the scenario
"A field left after the success still reports its error" green.

D4. Tests: a new jest file `FormPanelView.enterSubmit.test.tsx` (the existing `FormPanelView.test.tsx` is 311 lines;
no file may grow past ~400). It covers: Enter success shows no field error, focus on Submit; the field left after
success shows its error; Enter on an empty required field sends no request and shows no success status; click submit
unchanged. One e2e spec `e2e/hel1880-form-enter-submit.spec.ts` at 390x844 and 1280x800, one theme each plus the other
theme at 390, with a per-test user (`isolate`), checking the row count through the API: one row after a valid Enter,
none after an invalid Enter, one row after two quick Enters on a valid form (pending guard).

D5. Red evidence: the jest red run is written by the runner (`--json --outputFile=<path>`) and committed as
`.json`/`.txt` under the change dir before any implementation commit; mutation check: revert the fix and show the
test fails again. A red (and a mutation red) counts only when the runner output shows the success status "The row was
added." was reached and the test then fails on the field-error assertion; a timeout, a missing status, or any other
failure is not a reproduction (standing constraint C1).

D6. The "two quick Enters" e2e asserts only the row count (exactly one row while the first request is pending). A
second Enter that lands after the reset correctly shows the required error, so "no field error" is not asserted
there. The pending guard is exercised only if the first request is still in flight: route-delay the submit request
in that test.

D7. Not reproduced means: the executor stops, writes no product code, records `repro.md`, and returns
`NOT-REPRODUCED` to the orchestrator; the orchestrator raises the `--raise-only` escalation recommending
close-not-reproducible. The probe in D2 is a click-versus-Enter comparison in the same test file (the click path must
stay green while the Enter path is red).

## Risks / Trade-offs

- Focusing the button synchronously before the reset might cause a different focus sequence on screen readers; the
  status region is unchanged, so the announcement is unchanged.
- jsdom focus events may differ from browsers; the e2e spec is the browser proof.

## Planner Notes

- Self-approved: frontend-only, no migration, no new dependency (user-event is not installed; D1(a) uses
  focus + `fireEvent.submit` with focus in the input instead).
- Files: FormPanelView.tsx (295 lines), maybe useFormPanelValues.ts (195). No overlap with HEL-1025, HEL-1026,
  HEL-1875, HEL-2172.
