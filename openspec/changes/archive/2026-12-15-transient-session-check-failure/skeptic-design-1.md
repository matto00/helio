## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 0811455eec6bc7e25e82595a864ad420a20a322c (change dir uncommitted). Static review only: no servers, no tests run.

### What I verified (with evidence)

- The bug is live: bare `catch { dispatch(clearAuth()) }` in `authSlice.ts` `rehydrateAuth`.
- Retry policy (D1) is sound and terminates. The bounds agree with each other: 4 waits of at least 0.5+1+2+4 = 7.5 s;
  a 60 s `Retry-After` plus 3 s fits under 75 s; a second full-window `429` ends the check. A `401` has no added delay.
- `Retry-After` is in `withExposedHeaders` (`ApiRoutesServiceWiring.scala:320-322`), and the limiter sends delta-seconds.
- D7's premise is right: `AuthDirectives.scala` maps `Failure(_)` to `401` in all three directives (lines 86, 105, 123).
  helio-mcp `patCheck.ts` already reads `>= 500` as `unknown`. Landing beta maps `503` to "not available"; converse
  recovery treats `503` specially only with its own code. No frontend/MCP reader signs out on `503`.
- D3's consumer list matches the grep of every `auth.status` reader. `PageStatus` has `title`, `message`, `onRetry`,
  `retrying` as D2 assumes.
- Spec deltas: the MODIFIED requirements keep all existing scenarios and text apart from the intended changes
  (compared with `openspec/specs/` for frontend-auth-state, frontend-protected-routes, marketing-landing-page). The
  deltas are incomplete, see CR1, CR3 and CR5.
- Supersede rule traced against login, register, MFA, OAuth callback, logout and the 401 interceptor, see CR1-CR3.

### Verdict: REFUTE

### Change Requests

1. **Another user signing in over an unresolved check inherits the previous user's stored state (new cross-user leak).**
   Session resets run only on `clearAuth` (`store.ts` listener). Several of the reset stores are NOT keyed by user:
   `helio.pipelineDraft.*`, `helio.recentVisits`, `helio.dashboardSeen`, `helio.refinement.conversationId.*`
   (`sessionStorageAllowlist.ts`). Today any failed or `401` check clears them within one request. With this change:
   user A's tab reloads while the check is failing, the status is `loading` or `unavailable`, user B signs in on the
   ungated `/login`, D5 stops the loop without dispatching, and `clearAuth` never runs. B then sees A's kept drafts and
   recents. This holds even when A's session had expired and the retry would have answered `401`, which breaks the
   existing scenario "Session expired before a reload ... removed ... before anyone signs in again"
   (`pipeline-draft-mode-ui/spec.md`) and the intent of `sign-out-client-state-reset`.
   Required: a design decision, task and test so that a sign-in (login, register, OAuth, MFA) that completes while the
   page's session was never resolved discards the previous session's state before the new user's app renders, without
   ending the new session or dropping a pending MFA challenge. Also add a `pipeline-draft-mode-ui` MODIFIED delta: its
   "a page load whose session check fails" must become "answers `401`" and cover this case.

2. **D5 misses sign-in followed by sign-out.** The rule samples `status === "authenticated"` only when the loop wakes, so a
   login and logout that both fall inside one wait (up to 63 s) go unseen. `logout` swallows a failed request and clears
   local state anyway. In exactly the flaky conditions this ticket targets, the server session can survive, the loop
   wakes, gets `200`, and signs the user back in after an explicit logout. An attempt in flight across the login/logout
   can do the same with the older session's answer.
   Required: the check is also superseded when the session has ended since it started (for example compare
   `getSessionEpoch()` with its value at the start; `clearAuth` already bumps it), with a unit test and spec wording.

3. **The D8 rows for `login`/`register` rejected and `handleOAuthCallback` rejected are wrong.** The reducers write
   `status = "unauthenticated"` (OAuth also `currentUser = null`) on ANY failure, including `429`, `5xx` and network errors.
   - OAuth: `App` and `OAuthCallbackPage` both dispatch on load, and nothing orders the two answers. If the check answers
     `200` first and the callback then fails, the signed-in user becomes signed out and lands on `/login?error=...`, and
     the hint is removed. "The running session check still signs in on 200" holds only in the other order.
   - Login/register: if the check's retry answers `200` while a submit is in flight, `setAuth` runs, then `rejected`
     overwrites it with `unauthenticated` and `ProtectedRoute` sends the user to `/login`. The server session is still
     valid. The retries widen this race from milliseconds to over a minute.
   AC4 requires such callers to be fixed or truthfully listed.
   Required: a rejected sign-in must not replace an `authenticated` status; add tests for both orders and correct the
   table. `verifyMfa.rejected` is fine, because the challenge supersedes the check.

4. **D7 omits `confineScopedToken`, which contradicts the new spec requirement and fails open.** In
   `AuthDirectives.scala` its `onComplete(findPrincipalByTokenHash)` has `case _ => provide(None)`, so a FAILED scope lookup
   is read as "not a scoped token". The inner `authenticate` then runs a separate query (`findUserByTokenHash`, no scope
   check). If that one succeeds, as it may in a brief database blip, a pipeline-scoped PAT gets unconfined owner access.
   The delta says a failed token lookup SHALL answer `503` and SHALL NOT run the handler "on every route that resolves a
   caller"; as designed it would not.
   Required: `Failure` in `confineScopedToken` answers the same logged `503`, named in D7 and tasks 1.4/2.1, with a test
   where the scope lookup fails and the second lookup succeeds. `RateLimitDirective.resolveKey` may stay as it is (an
   unresolvable key is not limited, and authentication still decides); say so in D7, because it is another lookup site.

5. **The Retry presentation contradicts D3/D5 and the spec delta.** `rehydrateAuth.pending` sets `status = "loading"`, and the
   delta says that on `loading` `ProtectedRoute` SHALL render the loading indicator. D2 and the "Retry succeeds" scenario
   say the error state stays with "Retrying…". An implementer can read this two ways, and the literal one replaces the
   error state with a spinner.
   Required: state the mechanism (for example local state in `ProtectedRoute`, set on Retry and cleared when the status
   settles, with the auth status still `loading`) and add the exception to the requirement sentence and the loading scenario.

### Non-blocking notes

- The scaladoc of `completionIdentity` explicitly says a failed lookup "stays `401`"; task 2.1 covers correcting it. Also
  correct the comments in `signedInHint.ts` and `store.ts` ("a failed session check", "a failed rehydrate").
- D1's 105 s worst case applies to hanging connections, not a refused one. The Risks line "about 8-15 s" should say it
  covers only a backend that fails fast.
- Use whole, finite, non-negative `Retry-After` values only; anything else falls back to backoff. Test an HTTP-date value.
- For D6, the tab test should also confirm that a StrictMode double click on Retry starts one check only.
- Product choices in D2 and D4 (error state, ungated `/login`) are reasonable and consistent with the brief; no escalation
  is needed for them.
