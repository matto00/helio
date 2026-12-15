## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit: `acf66a7e97ee07e737a9970a0107e2ad40909c18`. Base resolved live: `b564d151748dfc544a2d449204c9c8ce9a9fe021`
(origin/main re-fetched; the branch is not behind).

### What I verified (with evidence)

Browser runs used my own isolated Chromium on port 7009, backend 9916 and DB `helio_hel1577`. Probes are
`skep-probe.cjs` and `skep-down.cjs` in the HEL-1577 scratch directory.

**Acceptance criteria**

| AC | Evidence |
| --- | --- |
| Only `401` clears auth; `429` waits `Retry-After`; `5xx` and network retry | `sessionCheck.ts` `judge`, `authSlice.ts` `rehydrateAuth`; live runs below |
| Loading state, not the login form, while unresolved | `ProtectedRoute.tsx`; `/login` never visited in the live runs below |
| Unit tests for `401`, `429`, `5xx`/network, `200` | `sessionCheck.test.ts`, with exact request times asserted |
| Other callers fixed or listed | design.md D8; I checked the rows that change state against the code |

**Real backend, nothing stubbed**

- Exhausted bucket: 125 requests gave 119 x `200` and 6 x `429`. Loading `/pipelines?deep=1` then sent one `429`, waited, and
  sent one `200` 50.6 s later. The page ended on the same URL and never visited `/login`.
- Backend killed, then restarted: five `502` answers, then the error state on `/pipelines?down=1`. After the restart, Retry
  from the keyboard answered `200` and opened the requested page. `/login` was never visited.
- Failed lookup (I renamed `user_sessions` in the lane DB): the API answered `503 Service temporarily unavailable`. An open
  app kept working its navigation with no sign-out. A reload made five attempts and reached the error state. After I renamed
  the table back, Retry recovered with the kept draft intact.
- Expired session: one `401`, then `/login`, and the hint was removed.
- Failed token lookup (`api_tokens` renamed): `503` on a normal route, on the hooks path and on the optional-auth panel list.
  Anonymous stayed `401` and a session stayed `200`. With the table back: scoped token `403`, expired `401`, unknown `401`.
  With the table gone, `confineScopedToken` is the first lookup to run, so this exercises its `503`.

**Sign-in flows after the reducer changes** (only `/api/auth/me` stubbed, plus the Google callback where named)

- User B signs in over A's unresolved check: A's kept draft is gone, B stays signed in, and no later check runs. A wrong
  password first showed no navigation and cleared nothing. The inline text "Invalid email or password" shows.
- `/login` with a valid session whose check is retried to `200` goes to `/home`.
- Register over an unresolved check, then log out: `/home`, then `/login` with the hint removed.
- Real MFA: the challenge survived an unresolved check, a wrong code stayed on the verify step, and a correct code opened `/home`.
- OAuth, callback stubbed: failure with a valid session ends on `/home`; failure when signed out ends on
  `/login?error=oauth_failed`; success and an MFA answer over an unresolved check both land correctly. Real Google sign-in
  was not exercised.
- No page errors in any scenario where I recorded them.

**Gates run by me**

- Frontend jest for auth, App, httpClient, session, kept draft and share viewer: 57 suites, 434 tests, all pass.
- Lint and typecheck: clean. `openspec validate --strict`: valid.
- Backend `AuthDirectives*` and `ApiRoutesCors*`: 8 suites, 50 tests, all pass.
- `e2e/hel1577-session-check-failure.spec.ts`: 5 of 5 pass.
- I did not repeat the full jest and `sbt testFull` runs. I rely on the evaluator's figures for those. Since the commit the
  evaluator reviewed, only text files under the change directory changed.

**Design judgment.** I viewed the waiting state (390 light, 1280 dark), the error state (390 light and dark, 1280 light) and the
retrying state (1280 dark). They use the shared `PageStatus` and `Spinner`, and tokens only. Both themes read correctly, the
text wraps cleanly at 390, and the layout does not jump. The wording is plain and makes no claim about being signed in or out.

Evidence, under `/home/matt/Development/helio/.concertino/runs/HEL-1577/evidence/.concertino/scratch/HEL-1577/skep-shots/`:
`error-390-light.png`, `error-390-dark.png`, `error-1280-light.png`, `retrying-1280-dark.png`, `slow-390-light.png`,
`slow-1280-dark.png`.

**Spec deltas.** Every MODIFIED requirement exists in the main specs and keeps its existing scenarios. Comments match the code.

### Verdict: CONFIRM

### Non-blocking notes

- `AuthDirectivesFailedLookupSpec` "answer 503 and never give the next request unconfined access" tests one request. "The next
  lookup" would be accurate.
- `specs/pipeline-draft-mode-ui/spec.md`: the first scenario's exclusion list names `/api/auth/me` and `/api/auth/mfa`; the
  interceptor now also skips `/api/auth/login`.
- A user whose retries end on a `429` reads "Can't reach Helio. Check your connection". That is slightly off for a rate limit,
  but Retry is still the right action.
- After a failed Retry, focus is on `<body>`. The evaluator reported this; it comes from the shared `PageStatus` pattern.

Cleanup: every test user was deleted by exact id, both renamed tables are restored, and my servers are stopped.
