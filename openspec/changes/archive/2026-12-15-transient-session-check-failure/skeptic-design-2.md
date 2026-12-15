## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 0811455eec6bc7e25e82595a864ad420a20a322c (change dir uncommitted). Static review only: no servers, no tests run.

### What I verified (with evidence)

Round 1 change requests:

1. **Cross-user state (resolved, D5a, task 4.1a, two spec deltas).** Traced against the code. `login`, `register` and
   `handleOAuthCallback` are in `EPOCH_EXEMPT_THUNKS` (`sessionEpochMiddleware.ts`), so a `clearAuth` dispatched inside the
   thunk bumps the epoch without dropping the thunk's own `fulfilled`. That reducer then sets the user or the challenge, so
   `clearAuth`'s `mfaChallenge = null` loses nothing. "Epoch still 0" is the right condition: a check starts only from
   `idle` or from Retry on `unavailable`, and both imply no `clearAuth` has run. `awaitWarmClear` is bounded at 1 s. The
   normal logged-out visitor has epoch 1 from the `401` and pays no delay.
2. **Sign-in then sign-out (resolved, D5).** The loop compares `getSessionEpoch()` with its start value, which every
   `clearAuth` bumps. Every superseded path leaves a settled status, so the loop cannot strand the app on `loading`.
3. **Rejected sign-ins (resolved, D5b, task 4.1b).** Removing the `status` writes is safe: `LoginPage`/`RegisterPage` read
   only `submitStatus`, `OAuthCallbackPage` reads no status, and `/login` is ungated. The existing "Failed login ... remains
   unauthenticated" scenarios still hold. `App`'s ref already dedupes the check, so dropping `handleOAuthCallback.pending`'s
   `loading` does not add a second one.
4. **`confineScopedToken` (resolved, D7, tasks 1.4 and 2.1).** `case _ => provide(None)` at `AuthDirectives.scala:169` is the
   fail-open site. Mapping only `Failure` to `503` keeps unknown and unscoped tokens passing through. A grep of every caller
   of the three lookup methods finds only `AuthDirectives` and `RateLimitDirective`; the latter is justified in D7, since
   authentication repeats the lookup inside it.
5. **Retry presentation (resolved, D2 and the protected-routes delta).** The local `retrying` flag is explicit, the
   requirement and loading scenario carry the exception, and `PageStatus` already has `onRetry`/`retrying`.

Judged afresh:

- **Interceptor change.** `/api/auth/login` is public and its `401` means a bad credential (or MFA-independent refusal), so
  skipping it is correct. It is also needed: otherwise a wrong password would wipe a session the check may still confirm.
  The delta also records the `mfa` and `google/start` exclusions, which already exist in `httpClient.ts`.
- **D1 bounds.** Backoff waits are at least 7.5 s in total; a 60 s `Retry-After` plus 3 s fits under 75 s; a second full
  window ends the check; worst case 105 s. A `401` has no added delay.
- **`503` consumers.** helio-mcp `patCheck.ts` reads `>= 500` as `unknown`; `familyClient.ts` reads it as `unavailable`.
- **Coverage.** Every AC and driver-brief item maps to a task, including red evidence, the login-form timing, the
  multi-tab request count, the cross-origin `Retry-After` check and the four screenshots. No placeholders found.

### Verdict: CONFIRM

### Non-blocking notes

- D5a's order leaves a small window: during `await awaitWarmClear()` the epoch is still 0 and the status still `loading`, so
  A's in-flight `200` can call `setAuth(A)` and show A's app for up to 1 s before `clearAuth` runs. It heals itself.
  Dispatching `clearAuth()` before the await as well closes it; please do so or cover the order in test 4.1a.
- Task 4.1 does not name an interceptor test. Add one to `httpClient.test.ts`: `401` from `/api/auth/login` neither clears
  nor navigates, and `401` from another path still does both.
- The session epoch is module-global and is bumped only by the real store's middleware. Auth-only test stores stay at epoch
  0, so the supersede and D5a tests must use the real store and isolate the module between tests.
- `authSlice.ts` is at 367 lines. Put the D5a helper in its own module so the file stays under about 400.
- The "Still checking…" text is only announced if its live region exists before the text is inserted. Keep the region
  mounted from the first render.
- Residual, not caused here: if another user signs in on a different tab, this tab's check answers `200` for that user
  without a reset, so the earlier user's kept drafts in this tab survive. A reload already behaves that way today.
