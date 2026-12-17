## Why

A form panel was seen showing the field error "Note is required" next to the success message "The row was added."
after an Enter submit (HEL-1880). The two messages contradict each other: either a row was added and the field error
is wrong, or a row was added despite failing validation. Nobody has reproduced it yet.

A likely mechanism exists in `FormPanelView.tsx`: Enter submits while focus is still inside the text input. On
success the form resets (values empty, touched cleared), then the deferred focus move to the submit button blurs the
now-empty input, and its `onBlur` marks the field touched again, so the live rule reports "Note is required". A mouse
click blurs the input before the submit, which would explain why it shows only after Enter.

## What Changes

- Reproduce first, in a unit test with real focus (user-event, Enter in the input) and in the running app at 390px and
  1280px in both themes, checking the dataset rows. Commit the red runner output before any fix.
- If it reproduces: fix the root cause, so a blur caused by the post-success focus move never marks a just-reset field
  touched. A field the user leaves after that still shows its error as before.
- Keep the existing guarantee that a client-blocked submit sends no request and adds no row, and prove it with
  the same Enter path.
- If it does not reproduce: build nothing and escalate with the evidence, recommending close-not-reproducible.

## Capabilities

### New Capabilities

### Modified Capabilities
- `form-panel-submit`: the "successful submit resets the form" requirement gains the guarantee that the reset form
  shows no field error, whatever control submitted it (Enter or the button).

## Impact

- Frontend only: `frontend/src/features/panels/ui/form/FormPanelView.tsx` and possibly
  `frontend/src/features/panels/ui/form/useFormPanelValues.ts`; a new jest test file next to them; one new e2e spec.
- No backend, schema or migration change. No running lane (HEL-1025, HEL-1026, HEL-1875, HEL-2172) touches these files.

## Non-goals

- The compact counter path (`useCompactCounterSubmit.ts`), which has no text input and no reset.
- Any change to when an error first shows (still on leaving a field, or on a submit attempt).
- Server-side validation, which already refuses an invalid row.
