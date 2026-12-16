## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed: the untracked planning artifacts on top of HEAD 1d61c78152dfdd8768f56b3f262e2bcb30a70b08 (= origin/main, fetched this round).

### What I verified (with evidence)
Round 1 fixes:
- CR1 (password length): fixed in D11, the proposal, task 1.3 and the `email-password-auth` delta. Bytes limit new passwords; login refuses only over 71 characters; the 40-character, 80-byte scenario and its mutation are listed. I relied on round 1's recorded jar run for the library's behaviour.
- CR2 (timing proof): fixed in D13, the scenario and task 3.1. `findByEmail`, `getPasswordHash` and `issue` all read `users`, so an `ACCESS EXCLUSIVE` table lock holds every stage for all five addresses. The three mutations are separate.
- All round 1 notes were taken up (D3 superseded rows, D5 `blocking`, D9 success action, D10 log text and the "ignore this" line).

Own review:
- `openspec validate password-reset-by-email --strict`: valid. Each MODIFIED block I compared (`email-verification`) keeps the main spec's scenarios.
- Token store (`EmailLinkTokenRepository`, V160): purpose is checked in every lookup, `users` is locked first, only an accepted send supersedes, a rejected one is deleted. D3's window change and unconsumed-only count fit `issue`, and "at the limit there is a live link" holds. V160's CHECK already allows `reset_password`, so the Google notice row needs no schema change.
- Atomicity: `consume` runs `onConsumed` in its own transaction, so D5's whole list commits or rolls back together.
- Sessions: `findValidSession` reads the database on each request, so deleting rows signs out at once. `createSession` has three callers: register, `mintSession`, `establishSession`. The last two are guarded; register creates the account.
- In-flight sign-ins: a `FOR SHARE` lock on `users` conflicts with the reset's `FOR UPDATE`, so either order is safe. The challenge insert is also guarded, so an old password cannot leave a fresh MFA challenge behind.
- MFA and lockout (D7): the counter is shared with `mfa/verify`, so keeping it for MFA accounts is right. No step touches `user_mfa` or backup codes.
- D2 meets both the "no mail except the verification link" ruling and recovery: the confirm route is public.
- Per-IP limit: D4 matches `IpLimitPolicy`'s pattern. Neither limiter adds a header to a successful answer, so headers stay equal across calls.
- Migration: origin/main tops out at V160; V161 is free.
- Every acceptance criterion, security requirement and driver-brief item has a decision and a task. PATs and MCP connections are reported to the owner, not decided.

### Verdict: CONFIRM

### Non-blocking notes
- `AuthService.scala` is 362 lines and `MfaService.scala` 319. The D5 guards and the login length rule may push `AuthService` past 400; plan the split (task 3.6 checks it).
- "Over 71 characters" at login must use `String.length` (UTF-16 units), the same measure the library uses, not code points.
- D3: state that the 60 s gap for reset links is also computed from unconsumed tokens only, or from all; either is safe, but `issue` computes both in one query.
- D5 step 2: refuse an empty or over-long token before hashing, as `EmailVerificationService.confirm` does (128 characters).
- 10 requests per hour per address will be shared by every e2e run from localhost; use the e2e rate-limit reset hook or the variable.
- D13: seed the over-limit account before taking the table lock, and release the lock in a `finally`.

### For the owner (not blocking)
1. Should a reset revoke access tokens and MCP connections, at least those created before the address was verified? Someone can sign up with a stranger's address and mint a token that outlives the real owner's reset (D6, Risks).
2. Every existing password account that never pressed a verification link is unverified, so its first reset takes two mails (confirm, then reset). This follows from the HEL-1715 ruling.
