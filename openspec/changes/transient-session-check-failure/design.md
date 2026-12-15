## Context

`App.tsx` dispatches `rehydrateAuth()` once per mount while `auth.status` is `idle` (a ref dedupes StrictMode, HEL-1620).
`ProtectedRoute` shows a spinner on `idle`/`loading` and redirects on `unauthenticated`. The thunk's bare `catch`
dispatches `clearAuth()`, which also bumps the session epoch, runs every session reset and removes the landing hint.

`Retry-After` is already exposed cross-origin (`ApiRoutesServiceWiring.corsSettings`, HEL-1990) and the rate limiter
sends whole seconds (1..60). This is measured on a `429` of `/api/auth/me`, not assumed.

## Goals / Non-Goals

Goals: only a `401` signs out; bounded retries; no endless spinner; no login form on a protected URL unless the server
said `401`; no delay for a logged-out visitor. Non-goals: see proposal.

## Decisions

### D1. Retry loop in its own module

`features/auth/state/sessionCheck.ts` holds the loop and policy; `authSlice.ts` (367 lines) keeps a thin thunk. The loop
returns one of `user`, `signedOut`, `unavailable`, `superseded`.

| Answer of one attempt | Result |
| --- | --- |
| `200` | signed in |
| `401` | signed out at once, no retry, no delay |
| `429`, `408`, any `5xx`, network error, timeout | retry, then `unavailable` |
| any other failure (`403`, `404`, a non-Axios error) | `unavailable` at once; never a sign-out |

Policy: at most 5 attempts. Backoff before attempts 2-5 is 1, 2, 4, 8 s with equal jitter (half fixed, half random).
When a retryable answer carries a `Retry-After` of whole, non-negative seconds (anything else, an HTTP date included, falls
back to backoff), the wait is that many seconds plus 0-3 s of jitter, never
less than the server asked. Each request has a 30 s timeout (a cold backend start may take tens of seconds). No wait may
end more than 75 s after the check started: if it would, the check ends as `unavailable` immediately instead of waiting.
75 s covers the longest possible rate-limit wait (60 s + 3 s). Worst case is therefore 75 s plus one 30 s request.

### D2. What the user sees

- First 4 s of an unresolved check: today's spinner, unchanged.
- After 4 s: the same spinner plus the text "Still checking your session…" (a local timer in `ProtectedRoute`, no Redux
  state), announced politely from a live region that is mounted from the first render. A `429` wait can last a minute; a bare spinner that long looks hung.
- Every retry failed: `auth.status = "unavailable"`. `ProtectedRoute` renders `PageStatus status="failed"` (DESIGN.md
  section 7) centred in the viewport: title "Can't reach Helio", message "We couldn't check your session. This is usually
  temporary. Check your connection and try again.", with a Retry button. No login form and no claim about being signed in
  or out, because the app does not know.
- Retry dispatches `rehydrateAuth()` again. While that runs the error state stays and the button reads "Retrying…"
  (disabled), the pattern `PageStatus` already has, so layout does not jump. Mechanism: `auth.status` is `loading` as for
  any check; a local `retrying` flag in `ProtectedRoute`, set on click and cleared when the dispatched thunk settles, keeps
  the error state rendered while `status` is `loading`. A second click while it is set does nothing. It ends in the app, `/login` (a
  `401`) or the error state again. The URL never changes, so a deep link survives.

### D3. `unavailable` is a new status, not a flag

Every consumer was checked: `main.tsx` treats non-`authenticated`/`unauthenticated` as "unresolved, keep what is applied";
`signedInHint` ignores it, so the landing page still sends the user to `/home`; `AppRail`, `PublicOnlyRoute` and
`MfaVerifyPage` compare with one specific status. No session reset runs.

### D4. `/login` and `/register` stay ungated

They render while the check runs, as today. Someone who opens `/login` asked for the form, and gating it would delay every
logged-out visitor. If a retry then answers `200`, `PublicOnlyRoute` sends the user into the app.

### D5. A sign-in or sign-out beats the check

Retries widen a window that used to be milliseconds: a user can sign in on `/login`, reach the MFA step, or sign in and
out again while the check waits. After every await the loop stops without dispatching when the session epoch
(`getSessionEpoch()`, bumped by every `clearAuth`) differs from its value at the start. The epoch is the single rule:
a check only starts at epoch 0 (the first load, or a Retry from `unavailable`, which exists only when the check was never
superseded), and every accepted sign-in at epoch 0 bumps it (D5a), so a sign-in that lands, an MFA challenge and a
sign-out all change it. An earlier draft also tested `status === "authenticated"` and `mfaChallenge !== null`; cycle 2
found them unreachable (no test could fail without them) and removed them. `unavailable` is only written while `status` is
still `loading`.

### D5a. Signing in over an unresolved check discards the earlier session's state

Session resets run only on `clearAuth`, and some stores are not keyed by user (kept pipeline drafts, recent visits,
dashboard-seen, refinement conversation ids). Until now every sign-in was preceded by a `clearAuth`, because any failed
check dispatched it. That is no longer true, so user B could sign in over A's unresolved check and see A's state.
Therefore `login`, `register` and `handleOAuthCallback`, once the server has accepted the sign-in and before they return,
run `dispatch(clearAuth()); await awaitWarmClear()` (in that order: the epoch bump at once supersedes a check in flight)
when no `clearAuth` has run since the page loaded (session epoch still
0). It runs on the MFA-required answer too, so `verifyMfa` needs nothing. The reducer then applies the new user or the
challenge, so neither is lost. The epoch bump also supersedes the running check. A failed sign-in clears nothing.

### D5b. A rejected sign-in does not decide the session

`login.rejected`, `register.rejected` and `handleOAuthCallback.rejected` set `unauthenticated` on any failure, so a check
that answered `200` first is overwritten and a valid session is shown as signed out. They stop touching `status` and
`currentUser`; `handleOAuthCallback.pending` stops setting `loading` (nothing on that page reads it, and the check that
runs beside it owns `loading`). `submitStatus` behaves as today. The session check alone decides `status` until a sign-in
succeeds. `verifyMfa` is unchanged: its challenge supersedes the check. The `httpClient` interceptor also skips `/api/auth/login`, as it
already skips `/api/auth/mfa`: a `401` there means a wrong password, not an ended session, and the form shows it inline.

### D6. Request volume

A check sends at most 5 requests over at least 7.5 s, so ten tabs send at most 50 of the 120/min budget. On a `429` each
tab sends one request when the window resets, spread over 3 s. StrictMode still sends one check (HEL-1620 guard test).
Verified by a test that counts attempts and records delays with a fixed random source, and by a browser run with several
tabs on an exhausted bucket.

### D7. Server: a failed lookup is `503`, not `401`

`AuthDirectives.authenticate`, `optionalAuthenticate` and `completionIdentity` map `Failure(_)` of the session/PAT lookup
to `401` and log nothing. Because the web interceptor signs out on any `401`, a database blip signs the user out on any
request, and helio-mcp reads it as "token revoked" (`patCheck.ts`, `familyClient.ts`). They now log the failure and answer
`503` with a curated body. Still fail-closed: the inner route never runs. `Success(None)` stays `401`. The log line carries
no token, hash or cookie.

`confineScopedToken` has the same flaw in a worse form: a failed scope lookup reads as "not a scoped token", so if the next
lookup succeeds a pipeline-scoped token gets unconfined access. It answers the same `503`. `RateLimitDirective.resolveKey`
stays as it is: a failed key lookup only means the request is not counted, and authentication still decides it.

### D8. Sweep: callers that could turn a non-401 into a sign-out

| Caller | Verdict |
| --- | --- |
| `rehydrateAuth` | the bug; fixed here |
| `httpClient` interceptor | acts on `401` only; D7 stops false `401`s; a wrong password no longer counts, D5b |
| `logout` | fine: the user asked to sign out; clearing local state on failure is specified behaviour |
| `login`, `register` rejected | wrong today: overwrite a session the check confirmed; fixed, D5b |
| `handleOAuthCallback` rejected | wrong today, same reason; fixed, D5b |
| `verifyMfa` rejected | fine: the challenge is kept, can be retried, and supersedes the check |
| Landing hint (`signedInHint.ts`) | fixed by consequence: it follows `auth.status` |
| Landing beta request (`betaRequest.ts`) | fine: "signed out" on `401` only, no state change |
| Public share viewer | fine: never runs the check; share reads do not touch auth state |
| Run-event and converse streams | fine: `401` marks the stream stale/unreachable, no sign-out |
| Service worker (`pwaConfig.ts`) | fine: never caches or answers `/api/**` |
| Backend auth directives | fixed, D7 |

The executor re-checks this table against the code and corrects it if a row is wrong.

## Risks / Trade-offs

- A backend that fails fast shows the spinner for about 8-15 s before the error state; one that accepts connections and
  hangs, up to 105 s. Acceptable: most deploy blips end sooner, and the text explains the wait.
- Tests that reject `getMeRequest` with a plain `Error` to mean "signed out" encode the bug; they change to a real `401`.
- `503` for a failed lookup changes a status clients may see. No client treats `503` as anything but temporary.

## Planner Notes

Self-approved: the error state with Retry (D2), the 4 s text, the numbers in D1, and including D7. D7 is in scope because
without it a temporary server fault still signs the user out, which is the defect the ticket names.

## Executor Notes (implementation)

D8 re-checked against the code; every row held, with these additions:

- `MfaVerifyPage` reads `status === "loading"` for its button. A sign-in that returns an MFA challenge sets
  `status = "unauthenticated"` (`login.fulfilled`) and supersedes the check, so the page never waits on a retrying check.
- Consumers of `auth.status` besides those listed in D3 (`main.tsx` preference gating, `AppRail`, `PublicOnlyRoute`,
  `MfaVerifyPage`) compare one specific value, so the new `unavailable` value changes none of them; `tsc` found no
  exhaustive switch.
- `helio-mcp` already treats only `401` as "revoked" (`httpApp.ts`: "only a 401 revokes; 429 / 5xx / timeout say nothing
  about the PAT"), so the new `503` from D7 reaches it as a temporary failure with no code change there. The connector
  completion page uses its own client (`connectorCompletionService.ts`) and does not read this status.

Implementation choices inside the design:

- "Unavailable only while still `loading`" is enforced in the reducer (`setUnavailable`), not only in the loop, so a
  late write cannot overwrite a sign-in.
- `discardEarlierSession` (own module, as the design gate asked) takes the `clearAuth()` action as an argument: the module
  cannot import `authSlice` (it is imported by it).
- `rehydrateAuth` reads `mfaChallenge` and `status` through `getState`, so its thunk type carries `{ state: { auth: AuthState } }`.
- The per-request 30 s timeout lives in `authService.getMeRequest` (axios `timeout`), not in the loop.
- Test seam: RTK's listener middleware keys listeners by `nanoid()`, so a spec that loads the real store must not freeze
  `Math.random` (found the hard way; noted in `sessionCheck.supersede.test.ts`).
