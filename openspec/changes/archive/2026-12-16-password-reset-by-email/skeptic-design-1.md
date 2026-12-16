## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: the untracked planning artifacts on top of HEAD 1d61c78152dfdd8768f56b3f262e2bcb30a70b08 (= origin/main).

### What I verified (with evidence)
- `openspec validate password-reset-by-email --strict`: valid. MODIFIED headers match the main specs; no scenario was dropped.
- `EmailLinkTokenRepository`: purpose-scoped `consume`, `users` row locked first, only an ACCEPTED send supersedes older links, a rejected one is deleted. V160 already allows `reset_password`. D3's "an account at its limit holds a live link under 1 h old" holds (3 per rolling hour, 1 h lifetime).
- `AuthService.attemptLogin`/`finishLogin`/`mintSession` and `MfaService.establishSession` do read, compare and insert in separate statements, so the D5 in-flight race is real. The `FOR SHARE` guard closes it under READ COMMITTED in both orders, and no path upgrades the lock.
- Every `createSession` caller is register, `mintSession` or `establishSession`; D5 covers the last two, and register creates the account itself.
- D7: `LoginThrottle` is shared by login and `mfa/verify`, so keeping the count for MFA accounts is right.
- D2: satisfies both the owner's ruling and recovery. `confirmRoute` needs no session. No Google account gains a password (`GoogleSignInResolver`).
- `ClientIpRateLimiter`/`RateLimitDirective`: D4's use, and the anonymous budget covering confirm, match the code.
- V161 is free (origin/main tops out at V160). The google-signin-button line is stale as the brief says.
- D11: disproved by reading the scala-bcrypt 4.3.0 sources and running the jar (CR1).
- D13: the proposed lock does not hold what it claims to hold (CR2).

### Verdict: REFUTE

### Change Requests
1. **D11 rests on a false fact and would lock out existing users.** The design says `bcryptBounded` "throws above 71 UTF-8 bytes". scala-bcrypt 4.3.0 (`build.sbt:304`) checks `pswrd.length > 71`, which is characters. Run against the real jar:
   ```
   chars=40 utf8bytes=80 -> hashed, verifies=true
   chars=30 utf8bytes=90 -> hashed, verifies=true
   chars=72 utf8bytes=72 -> THROWS IllegalArgumentException
   ```
   So an account whose password is at most 71 characters but over 71 bytes (accented, CJK, emoji) can register and sign in today. D11, task 1.3 and the `email-password-auth` delta ("A login with a longer password SHALL be answered like any wrong password") would answer its correct password with `401`, and charge the lockout.
   Required:
   - New passwords (sign-up and reset): keep the 71-byte limit. Give the true reason: bcrypt ignores bytes past 72, and the library throws past 71 characters with the password in the exception text.
   - Login: treat as wrong, without calling the library, only a password over 71 CHARACTERS (no account can hold one). One at or under 71 characters but over 71 bytes must still be checked as today.
   - Correct D11, the proposal bullet, task 1.3 and the delta. Add a scenario and a test: an existing account with a 40-character, 80-byte password still signs in. Mutation: use the byte rule at login, test turns red.

2. **D13's proof does not hold the job where it says, so it cannot catch an awaited lookup.** `SELECT ... FOR UPDATE` on a row does not block plain reads. `findByEmail` and `getPasswordHash` are plain `SELECT`s, so they finish; only `issue` (`lockUser`) waits, and only for the one locked account. For an unknown address nothing is stuck. A route that awaits only the lookup and D2 branch choice (two queries for a known address, one for an unknown one) passes this spec, though D1 forbids it. The matching spec scenario ("the account's database row is locked") has the same gap.
   Required: hold every lookup, e.g. `LOCK TABLE users IN ACCESS EXCLUSIVE MODE` from a second connection, or an injected lookup that never completes, plus the never-completing sender for the send stage. List three separate mutations, each recorded red: await the lookup only; await the issue; await the send. Update D13, the scenario and task 3.1.

### Non-blocking notes
- **Logs.** The shared send class must use one fixed text for every mail the request job sends (reset, verification, Google notice). Today's "Applying a verification send result failed" would name the branch. `HttpResendEmailSender` also logs on rejection or failure; its lines carry no address, so that is acceptable, but the log test should include them.
- **D3 wording.** Say that "spend every other unconsumed reset token" sets `consumed_at` on superseded rows too, as `consumeVerifyEmail` does. If only live rows are spent, superseded ones still count and the "always has a live link" property breaks after a reset.
- **D5 step 3.** There is no dedicated blocking dispatcher in the codebase; `SqlConnectorDriver` uses `scala.concurrent.blocking`. Name that instead of "if the codebase has one".
- **D9 edge.** A browser signed in as account A that resets account B stays signed in as A, so "Sign in" -> `/login` bounces to `/home` through `PublicOnlyRoute`. Choose the success action from the re-checked session state.
- **Unverified mail variant.** Keep a "if you did not sign up or ask for this, ignore it" line; this mail can reach someone whose address another person registered.

### Owner decision
None is needed before code. Keeping Personal Access Tokens and MCP connections is today's behaviour, and revoking them later is additive. Put one question to the owner in the morning, before merge if possible: someone can register a stranger's address and mint tokens; after the real owner verifies and resets, those tokens keep access. Should a reset revoke them, at least for an account verified only after the tokens were created? D6 and Risks state this honestly.
