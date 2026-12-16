## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `4cff1e8bc18817a1b81d5d520bf7e2385e7f3259` against base `402e30e4e991a1c568c6be9e361444662ac1b898`, resolved live with
`resolve-review-base.sh` (re-resolved at the end, unchanged).

### What I verified (with evidence)

**Gates I ran on this merged HEAD**
- Full frontend jest, 3 workers: 1251 suites, 12778 tests, all pass.
- `typecheck`, frontend `lint`, `format:check`, `check:schemas`, `check:openspec`: clean.
- Backend (`testOnly` over email verification, link tokens, beta, RLS guard, AuthDirectives, Google OAuth, MFA, login throttle, auth
  service and V119 migration specs): 519 tests in 34 suites, 0 failed. I did not run the full backend suite.
- Playwright on this run's ports and lane database: both `hel1715` specs and `hel1577-session-check-failure` (30 passed); then
  `hel1585` route tour, `hel1574` rail and list, `hel1838` and `hel1782` (22 passed). The second set checks the one layout change that
  touches every page, `.app-body` becoming a column.

**Changes after the evaluator's pass (the merge and `4cff1e8bc`)**
- `refreshCurrentUser` captures the session epoch and drops an answer from an ended session. This is the same rule `rehydrateAuth`
  uses, and is needed because the middleware gates thunk lifecycle actions but not a plain `setAuth` dispatched inside one.
- `VerifyEmailPage` reads the store when the confirm answers, so a session check that finished meanwhile is honoured.
- Both are really tested: with each fix reverted, 3 tests went red (sign-out, different account, session known mid-confirm). Restored.
- A failed `/api/auth/me` here signs nobody out: the 401 interceptor skips that URL, and the thunk keeps the user it holds. The code
  comment giving the reason is wrong (note 2).
- HEL-1577's own e2e spec passes with this change in the tree.

**Acceptance criteria**

| AC | Evidence |
| --- | --- |
| AC1 | `AuthService.register` calls `startOnRegister`; `consumeVerifyEmail` flips the user in one transaction under the user row lock |
| AC2 | Coded `400`s; e2e shows expired, used, invalid and missing states, each with resend or sign-in |
| AC3 | `EmailVerificationOwnerAndWelcomeSpec`: free before, after, and after a later login. No code here writes a tier |
| AC4 | Welcome is sent only from the confirm that flipped the row, or on Google account creation |
| AC5 | Only `sha256Hex` is stored; request `toString` redacts; the confirm body is hand-parsed so a rejection cannot echo a token |
| AC6 | Banner shown with the app usable; `EMAIL_UNVERIFIED` on request and redeem before any send, cooldown or code use |
| AC7 | V160 backfills Google rows only and touches no tier; no bulk send exists |
| AC8 | 60 s and 5 per 24 h, in the database; `send` takes no address; the token names its own account |

**Security points in the brief**: purpose is part of the token lookup, so kinds cannot be swapped; FORCE RLS with deny-all and an
explicit grant; links come only from `HELIO_APP_URL`; a PAT is refused before any read; nothing is posted on page load; the no-Referer
proof is behavioural (e2e).

**Design judgment**: I looked at every state at 390 and 1280 px in light and dark, captured fresh from this HEAD. The banner is a row in
the flow, wraps a long address without overflow and uses existing tokens. The page uses the existing auth card. Both themes match
sibling screens. No divergence worth blocking on.

### Verdict: CONFIRM

### Merge condition (carry forward)
`origin/main` still has no V159 (reserved for HEL-2043). If V160 is deployed first, Flyway without `outOfOrder` fails at startup when
V159 arrives. Check migration order, not only uniqueness, immediately before merge.

### Non-blocking notes
1. The reverse of the fixed race remains: if the confirm answers while the first `/api/auth/me` is still in flight, and that answer was
   read before the confirm committed, a verified user sees the banner until reload or until pressing "Send". Narrow and self-healing.
2. The comment in `refreshCurrentUser.ts` says a 401 "is handled by the global interceptor". The interceptor skips `/api/auth/me`, so a
   401 is simply ignored there. Behaviour is fine, the stated reason is not.
3. `refreshCurrentUser` also replaces `preferences` with the server copy, so a preference save in flight at that moment could briefly revert.
4. At 390 px the banner text starts at 20 px while the command bar and page content start at 12 px.
