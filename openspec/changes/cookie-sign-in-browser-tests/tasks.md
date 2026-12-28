## Standing Constraints

- [C1] The cookie comes only from the real `POST /api/auth/login` answer; its attributes are never written by hand and its value is never printed.
- [C2] Sign-in, sign-up, session and sign-out tests keep the form; when unsure, keep the form and list the file in left-out.md.
- [C3] No test removed or renamed, no assertion, timeout, budget or rate limit changed; the list of test titles is identical before and after.
- [C4] Changes stay inside `e2e/**` and this change directory; no product, backend, workflow or permission file.
- [C5] Nothing is pushed and no CI run is started until the driver gives the slot.
- [C6] At most 2 Playwright workers and one batch at a time, under `nice -n 19`, on the lane database.

## 1. Helper

- [x] 1.1 Write `signInWithCookie` (D1, D2); prove it: signed in as the right user, red on refusal, red on a missing cookie, same cookie attributes as the form (proofs.md)
- [x] 1.2 Switch `loginThenIsolate` and `registerAndLogin` (D3), add `form: true`
- [x] 1.3 Keep the form where D4 and D5 say so; read the files that name sign-in or the marker
- [x] 1.4 Use the helper in the two guards (D7): the contrast guard uses it; the focus guard's population changed with it, so it was left as it was (left-out.md)

## 2. Plain swaps

- [x] 2.1 Go through the "goto-next" sites in call-sites.txt one by one (D6); write left-out.md with each site left and why
- [x] 2.2 Go through the "separate call" sites one by one (D3a), and the sites that seed before signing in (D8a)
- [x] 2.3 Update e2e/README.md (helpers and "Guard ordering")

## 3. Verify

- [x] 3.1 Test titles identical before and after
- [x] 3.2 Save changed-tests.txt (how: design, Verification). Run every changed test, two passes, one of them with the opt-in tests on; a failure is looked into, never re-run away; runs.md gives expected, passed, failed and skipped per batch and names every test not run
- [x] 3.3 Lint, format, e2e type check, e2e script checks
