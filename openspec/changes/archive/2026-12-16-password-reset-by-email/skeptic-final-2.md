## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed `0a5b66de726d7892de3f43e5e47dae34435ee3ec` against base `0d0471b64` (origin/main, resolved live).

It ships. Both round 1 defects are fixed, and I could not get a token, MCP connection or old sign-in to survive a reset.

### What I verified (with evidence)

**Round 1 items**

| Item | Result |
| --- | --- |
| Blank password accepted at reset | Fixed. Ten spaces get `400`, the link stays usable and nothing is revoked. The page shows "Enter a password." |
| Flaky `PasswordResetRequestRoutesSpec` | Fixed. 10 of 10 runs green, together with the two new lock and revocation specs (23 tests per run) |

**Real tokens over HTTP** (`live.mjs`, running backend, reset reported unavailable, link hashes seeded by SQL)

| Check | Result |
| --- | --- |
| Two access tokens and two sessions, before and after | `200`, then `401` for all four |
| Refresh family: rotate and create after the reset | `401`, `401` |
| Another user's token, session and family | still work |
| Weak, blank, tampered, empty and wrong-purpose attempts | `400`; tokens, sessions and family intact |
| Four uses of one link at once | one `reset`, three `RESET_LINK_USED` |
| The used link again, after a new sign-in and a new token | `RESET_LINK_USED`; the new token and session live on |
| Minting with the ended session | `401`, no row |
| Share link | still `200` |
| Family delete forced to fail inside the reset | `500`; old password, session and token still work; the same link then succeeds |
| Audit row | `sessionsEnded`, `accessTokensRevoked`, `refreshFamiliesRevoked`, and nothing else |

**Contention.** 40 rounds, each with two resets against token creates, a revoke, family creates and rotates, and old-password sign-ins.
- Every round had exactly one winner. No token, family, session or challenge survived.
- 35 token creates and 14 old-password sign-ins got in first, and their tokens and sessions were gone afterwards.
- No `5xx`, and Postgres counted no deadlocks.
- Not covered: the hook runs in this test were refused (`422`) before a run row was written, so reset against a starting run was not exercised. I judged that case by reading. The rare deadlock that design D6 accepts is real. If the reset loses it, it fails and rolls back like the forced failure above.

**Account hiding, purpose, MFA and lockout**
- A reset token cannot verify an address, and a verification token cannot reset a password.
- With MFA: the pending challenge dies, the next sign-in still asks for a code, and the MFA row is unchanged. The lockout stays with MFA and clears without it.
- `request` answers from the address shape and configuration only; the timing, log and same-answer specs pass. I did not drive a live `202`, because that needs email configured.
- The live backend log holds no token, password or address from these runs.

**`helio_privileged`.** `PasswordResetGrantsSpec` runs the whole transaction without a superuser, including the family cascade and a `pipeline_runs` row under forced row security. It passes. V161 is still free on origin/main.

**The new tests can fail.** I kept scoped tokens, dropped the session check on create, dropped the password check on the MFA challenge, and dropped the challenge check on `mfa/verify`. Four tests failed, one for each. All reverted.

**Pages** (light and dark, 375 and 1280 px, real reset in the browser)
- The warning stands above the button: "Resetting your password also disconnects every access token and connected app, such as an MCP connection. You will need to set them up again. Share links keep working."
- The success page repeats it, and so does the notice mail text.
- `/reset-password` is served with `no-referrer`, the token leaves the address bar, and nothing is sent on load.
- The pages match the existing auth card in both themes, with no page scroll.

**Gates I ran.** 36 related backend suites: 323 passed. 446 related frontend jest tests and 33 helio-mcp refresh tests passed. Lint and typecheck are clean. I did not repeat the full backend suite or the repo e2e specs.

Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1716/evidence/.concertino/scratch/HEL-1716/skeptic2/` (`live.mjs`, `shots.mjs`, `sheet-{phone,desk}-{light,dark}.png`). Faded cards on the sheets are the card's entry animation.

**Acceptance criteria**

| AC | Result | Evidence |
| --- | --- | --- |
| AC1 | met | live sign-in with the new password, refused with the old one; the email itself is covered by specs |
| AC2 | met | code read; timing and same-answer specs |
| AC3 | met | live codes; refused page with "Request a new link" |
| AC4 | met | two live sessions both ended |
| AC5 | met | live MFA sign-in after a reset |
| AC6 | met | sha256 only in the table; log spec and live log |
| AC7 | met | tables above; the code-exchange case by the helio-mcp tests |
| AC8 | met | pages, notice text, audit row, share link |

### Verdict: CONFIRM

### Non-blocking notes
- A `500` from the reset shows "Could not reach the server. Check your connection and try again." The retry is right, the cause is not. "Something went wrong" would be truer.
- `McpRefreshFamilyResetLockSpec` waits a fixed 800 ms for the reset to reach its lock. It can pass without the overlap on a slow machine, but cannot fail wrongly.
- Re-check V161 on origin/main immediately before the merge.
