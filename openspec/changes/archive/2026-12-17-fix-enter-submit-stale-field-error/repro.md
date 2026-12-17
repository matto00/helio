# HEL-1880 reproduction

All outputs below are runner-written (jest `--json --outputFile`, Playwright `json` reporter via
`PLAYWRIGHT_JSON_OUTPUT_NAME`), copied verbatim into this directory. Lane dev server on 7312, lane DB helio_hel1880.
The browser matrix was run through the Playwright test runner (`e2e/hel1880-form-enter-submit.spec.ts`) instead of the
shared Playwright MCP browser, so every cell is a recorded runner result.

## Jest (`red-jest.json`, `FormPanelView.enterSubmit.test.tsx`)

| Test | Result |
| --- | --- |
| Enter in a filled field (input focused, `fireEvent.submit`) | FAIL: status "The row was added." reached, focus on Submit reached, then `Note is required` found (`<p class="ui-form-field__error" role="alert">`). Meets C1. |
| Click submit with the button focused | pass |
| Field left after success still reports its error | pass |
| Enter on an empty required field: no request, no success | pass |

Click-versus-Enter probe (D7): click path green, Enter path red. Focus location is the only difference.

## Browser (`red-e2e.json`, runner Chromium against http://localhost:7312)

| Cell | Filled Note + Enter | Empty Note + Enter | Two quick Enters (submit delayed 1.5 s) |
| --- | --- | --- | --- |
| 390x844 light | REPRODUCED: status "The row was added." then "Note is required" present | no row, error shown, no success (pass) | n/a |
| 390x844 dark | REPRODUCED | pass | n/a |
| 1280x800 light | REPRODUCED | pass | one submit request, one row (pass) |

Failure is on `expect(form.getByText("Note is required")).toHaveCount(0)` after the status text, the toBeFocused on
Submit having already passed (C1 satisfied). Row counts via the API: the valid cases fail before the count check, so
row count after a valid Enter is not asserted in the red run; empty Enter asserted 0 rows (pass); two quick Enters
asserted exactly 1 row and 1 request (pass).

## Conclusion

Reproduced, the message that is wrong is the field error (stale). Failed validation never adds a row, and a double
Enter is guarded. Consistent with H1: focus stays in the input through the request, the post-reset effect moves focus
to Submit, the input's focusout touches the now-empty field. D2 probe (error absent before the focus move) is done by
the fix step below.

## After the fix (D3: focus the Submit button synchronously before `values.reset()`)

- Mutation (`mutation-jest.json`, fix reverted): 1 failed, 3 passed; status reached, then fails on "Note is required"
  (C1 met). Restored fix: 4 of 4 pass, all 14 form suites (115 tests) pass, full frontend jest 1318 suites pass.
- `green-e2e.json`: hel1880 spec (all 7 cells) plus hel1087 and hel1090 form specs, 16 passed.
- A narrow fix needed no change to the test assertion order; the valid-Enter e2e now also asserts the row count (1).
- jest-dom `toBeInvalid()` also treats an empty `required` input as invalid, so the jest test asserts
  `aria-invalid` is not "true" instead.
