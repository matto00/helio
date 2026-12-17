# HEL-1880: Form panel at 390px shows "Note is required" next to "The row was added." after an Enter submit (unreproduced)

## Description

HEL-1840's final-gate skeptic, while checking the multi-denial toast at 390px, saw a form panel show the field error
"Note is required" next to the success message "The row was added." after submitting with Enter. HEL-1840 did not
touch form-panel code, and nobody has reproduced this yet. The owner chose to file it.

The two messages contradict each other. Either the row was added and the validation error is stale or wrong, or the
submit went through despite failing validation. The second would be a data-correctness problem.

## Do

- Reproduce first, at 390px and on desktop, in both themes. Try a multi-field form with a required "Note" field: fill
  it and press Enter; press Enter with it empty; submit twice quickly.
- Check whether the row really landed (dataset rows), and which message is wrong.
- If it reproduces, find the root cause (for example, a validation pass running on the cleared form after a
  successful submit, or an Enter handler submitting while validation runs) and fix it. If it does not reproduce,
  record what was tried and close it.

## Acceptance criteria

- [ ] Reproduced with evidence, or shown not to reproduce after the steps above.
- [ ] If real: a red-first test, and after the fix a successful submit never shows a field error, and a failed
      validation never adds a row.

## Driver notes (claims, verified by the lane)

- If it does not reproduce after the ticket's steps and a widened attempt (StrictMode, slow network, mobile keyboard
  Enter), build nothing: record what was tried and escalate (--raise-only) recommending close-not-reproducible. The
  owner closes the ticket, not the lane.
- No migration expected.
