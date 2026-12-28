# Design

## Context

`uiLogin` (e2e/support/isolateLivePage.ts) loads `/login`, fills the form, waits for `/home`. Most callers then leave for
`about:blank`. Counts and measurement: step1-measurement.md. Every login call site with its class: call-sites.txt (static analysis,
a claim to check at each site, not a fact).

## Decisions

**D1. The helper.** New file `e2e/support/cookieSignIn.ts`, `signInWithCookie(page, credentials)`:
`page.context().request.post("/api/auth/login", ...)` with the CSRF header. That request context shares the page's cookie jar, so
name, HttpOnly, SameSite, Secure and host come from the server's own Set-Cookie; nothing is copied or typed by hand. The page
gets its own session, separate from the one `request` got from registering, exactly as with the form. The backend writes the
same "Signed in" audit row. `page` is not navigated: a fresh page is already on `about:blank`; if it is not, the helper goes there.

**D2. It fails loudly.** It throws, naming the status and never a cookie value, unless the answer is 200, the answer's user has the
email asked for, and the jar gained the session cookie the response set (the jar's value equals the one in Set-Cookie, compared
in memory; no value in any message). These checks run in every one of the changed tests, so no new permanent browser test is added. One-off proofs, saved
with the change: (a) a page opened after the helper is signed in as that user, on two pages with two users; (b) red runs for a wrong
password, and with the server's answer lacking the cookie; (c) cookie attributes of the form path and the helper path are equal
(value compared only by being present).

**D3. What switches through the shared helpers, with no edit at the call site.** `loginThenIsolate`; `registerAndLogin` with
`isolate: true`; `registerAndLogin` with `waitForShell: true` (the page still opens `/dashboards` and waits). With neither flag the
form stays, because the test may use the open page. A new option `form: true` forces the form.

**D3a. "Separate call" sites** (34 sites, 121 tests, marked "blank, separate call" in call-sites.txt, plus the "shell-then-blank, separate
call" ones). They call `registerAndLogin` without `isolate` and go to the blank page on their own line. Read each one. Where nothing between the
two calls uses the page, pass `isolate: true` and drop the separate call. Work between them that does not need the page (an API call such as
`seedTypeStyle`/`setPref`, a listener) keeps its order after the sign-in. Otherwise leave the site and list it in left-out.md. The sign-in
specs of D4 are not touched.

**D4. Who keeps the form.** Every spec named in the brief (auth-cookie-migration, hel1562, hel1577, hel1715, hel1716, hel1923, hel2161,
hel1010) plus hel1634 (sign-out and user switch), and any other test whose subject is signing in. Only hel1562 reaches a switched path (its `waitForShell`), so it
passes `form: true`. hel1715 has no flag (four sites blank the page with a separate call), so it keeps the form with no edit; D3a leaves it alone. The executor reads every other
file that names sign-in, sign-out, session, password, "Signed in" or `helio.signedIn`, and keeps the form when unsure.

**D5. Browser marker.** The form leaves `helio.signedIn` in browser storage, which `/` needs. The helper does NOT write it: an init script
would write it again after a sign-out. The only non-sign-in test that opens `/` (hel2094-shared-pipelines-palette-recents) keeps the
form; if other tests turn out to depend on the marker they keep the form too.

**D6. Plain swaps among the rest.** At a call site whose next page action is always its own `page.goto`, add `isolate: true` (or use
`loginThenIsolate` for `uiLogin`). Not done where anything reads the open page first, where the test measures a warm load, or where a
wrapper serves mixed callers (hel2029-backgrounds.ts, hel2033 handles, hel2283). The files HEL-2308 edits
(hel1582*, hel1631*, hel1685-draft-polish, hel2288*, support/hel1582Phone/**, support/hel2288.ts) are not edited and are listed.

**D7. The two guards** use `signInWithCookie` instead of `addCookies`. focus-presence then gets a "Signed in" audit row on `/settings`;
its population check decides whether that is neutral, and if not the site is listed and left as it was. In `cell.ts` the helper REPLACES the
existing sign-in over `request`; a second one would add a second audit row. README's "Guard ordering" is updated to match.

**D8. Cold start.** The form warmed the browser's module cache; now the test's own first page is the cold one. A test with a timing or
request-count limit could react. Every changed test is therefore run after the change; one that only passes with the form keeps
it, with the reason written at the call site and in left-out.md. No limit or timeout is raised to make a test pass.

**D8a. Data seeded before the sign-in.** Where a test or helper seeds first and signs in after (hel2042, support/hel2043-proposal-card.ts, and any other
found), the form's `/home` load ran against the seeded data: it picked a board, wrote a recent visit, could repair a layout. Read
those sites for an assertion that needs that (it would fail) or that could now pass because nothing happened (it would not); the latter
keeps the form and is listed.

**D9. Audit.** Session count and audit rows per user stay as with the form (register, then one sign-in).

## Risks

- A test passes for the wrong reason: D2's checks, plus the assertions of the changed tests, which need data only that user has.
- Sign-in rate limit: the same endpoint is called once per test as before, so the count is unchanged; a 429 is a finding.
- What only the PR's CI run can show: behaviour on slower runners, the real saving, and the leg balance (`e2e/shard-weights.tsv` is
  stale after this change and may only be regenerated from CI figures).

## Verification

**Which tests are "changed".** `count.cjs` (static call graph) run on the changed tree over `playwright test --list` of ALL projects gives every test that
reaches `signInWithCookie`; the list is saved as changed-tests.txt. Files outside the `dev` project are worked out the same way:
`@prod-build` tests that reach the helper are run once against the production build if they can be on this machine, or listed as left to
the PR's CI job, which runs them; quarantined and `*.regression.spec.ts` files that reach it are type-checked, not run, and named.

**Runs.** Two full passes of the changed tests in batches under 10 minutes, 2 workers, JSON reports kept. In one of them the opt-in tests
run too (`HELIO_REFRESH_MATRIX=1`, about 8 minutes; `HEL1575_MEASURE=1` only if its file says a lane can run it, otherwise named as not run).
runs.md gives, per batch, expected, passed, failed and skipped counts, with each skip's reason: a skip is never counted as a pass. Compare the set of test
titles before and after (`playwright test --list`): identical. `npm run check:e2e-types`, lint, format, and the e2e script checks.
