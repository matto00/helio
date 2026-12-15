## Standing Constraints

- [C1] Never read or print any .env file, scripts/concertino/.concertino.env or the process environment.
- [C2] No pkill/pgrep/killall; stop only own processes by exact PID; leave nothing running.
- [C3] Only a 401 from the session check may clear auth; every guard is shown red by a mutation.
- [C4] Raw runner output (not summaries) is committed as .txt under this change's evidence/ directory.

## 1. ### Evidence first (red)

- [x] 1.1 Write the failing unit tests for 429, 5xx, network and "every retry fails"; save the raw red output to evidence/red-unit.txt
- [x] 1.2 Reproduce in a browser on the unfixed build: 429 (a really exhausted bucket), 503 and network failure all land on /login; save raw output to evidence/red-browser.txt
- [x] 1.3 Measure, unfixed, the time from navigation to a visible login form for a logged-out visitor (at least 10 loads)
- [x] 1.4 Write the failing AuthDirectives tests for a failed session, PAT and scope lookup (the last with the second lookup succeeding); save raw red output to evidence/red-backend.txt

## 2. ### Backend

- [x] 2.1 AuthDirectives: a failed lookup answers 503 with a curated body and logs the failure without the credential, in all three identity directives and confineScopedToken; correct the scaladoc
- [x] 2.2 Check every consumer that relied on 401 for a failed lookup (completion page, helio-mcp) and note the result

## 3. ### Frontend

- [x] 3.1 Add features/auth/state/sessionCheck.ts with the retry policy of design D1, and a timeout on getMeRequest
- [x] 3.2 rehydrateAuth uses it; add the `unavailable` status and the supersede rule (D5); correct the stale comments (authSlice, signedInHint, store, keptDraft)
- [x] 3.2a Sign-in over an unresolved check discards the earlier session's state (D5a); rejected sign-ins leave status alone and the interceptor skips /api/auth/login (D5b)
- [x] 3.3 ProtectedRoute: delayed text, error state with Retry, "Retrying…" (D2)
- [x] 3.4 Re-check the sweep table (D8) against the code and correct any wrong row

## 4. ### Tests

- [x] 4.1 Unit tests for every row of the D1 table, Retry-After bounds and fallback, attempt and time caps, jitter range, supersede by login, MFA challenge, and login then logout; hint kept
- [x] 4.1a Against the real store: B signs in (login, register, OAuth, MFA) over A's unresolved check and A's kept draft, recents and seen stamps are gone while B's session or challenge stands; a failed login clears nothing
- [x] 4.1b Check answers 200 before and after a rejected login, register and OAuth callback: the user stays signed in
- [x] 4.1c httpClient.test.ts: a 401 from /api/auth/login neither clears nor navigates; a 401 from another path still does both
- [x] 4.2 ProtectedRoute tests: delayed text, error state, Retry success, Retry failure, Retry answered 401, double click starts one check
- [x] 4.3 Change existing fixtures that mean "signed out" to a real 401 rejection, and list them
- [x] 4.4 One fast e2e spec (per-test users): 429/503/network then 200 stays in the app; all failing shows the error state and Retry recovers; 401 goes to /login
- [x] 4.5 Mutations that turn each new guard red, saved raw to evidence/mutations.txt
- [x] 4.6 Measure: login-form time after the change against 1.3; several tabs on an exhausted bucket (request count per minute); Retry-After present and exposed on a cross-origin 429 of /api/auth/me. Save to evidence/measurements.md
- [x] 4.7 Screenshots of the delayed-loading, error and retrying states at 390 and 1280 px, light and dark (in scratch, not committed)
- [x] 4.8 Full gates: lint, typecheck, format check, frontend jest, backend auth and completion specs

## Fixtures changed for 4.3 (each meant "signed out" and rejected with a plain Error)

- `frontend/src/features/auth/state/authSlice.test.ts` "sets unauthenticated when getMeRequest rejects": now `unauthorizedError()` (a real 401).
- `frontend/src/features/auth/state/signedInHint.test.ts` "is cleared when the session check fails": now a real 401, renamed; plus a new test that a no-answer check keeps the hint.
- `frontend/src/app/App.phoneSheet.test.tsx` "redirects unauthenticated user from /pipelines to /login": real 401.
- `frontend/src/features/dashboards/ui/PublicDashboardViewerPage.routing.test.tsx` module mock of `getMeRequest`: real 401 shape.
- Assertions changed by D5b (a rejected sign-in no longer decides `status`): `authSlice.test.ts` "sets unauthenticated status on login failure" -> "leaves the session status alone on login failure" (status stays `idle`, currentUser null, submitStatus idle); `authSlice.preferences.test.ts` "sets unauthenticated state on OAuth callback failure" -> "leaves the session status alone ..." (status stays `idle`).
- New shared fixture `unauthorizedError()` in `features/auth/test/authSliceFixtures.ts`.
