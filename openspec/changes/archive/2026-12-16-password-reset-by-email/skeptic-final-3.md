## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed head: `e94e1d2ef5a7947dd019af895c0d31a5b5b0485a`, against base `6b17fc47f` (current `origin/main`, resolved live).

The product code is sound: I found no defect in the reset, the revocation, the limiter or the merged headers. I refuse
this head for two small merge leftovers, one in the API contract doc and one in a test. `evaluation-7.md` also failed
this same head on them; I found the first before reading that report, and confirmed the second myself.

### What I verified

**Runs at this head**

| Check | Result |
| --- | --- |
| Backend, 39 suites: reset, password length, email link, verification, MCP families, IP limits, CSP, API tokens | 288 passed, 0 failed |
| Frontend jest: hosting, landing, auth, app, pwaConfig | 806 passed |
| Lint, typecheck, format, e2e types, schemas, openspec, spec structure, Scala quality, migration versions, hosting headers, tokens, credential leak, API URL guard | all exit 0 |
| Dev e2e: hel1716, hel1715, modal scroll extent | 78 passed, 4 skipped (`dashboard-dialogs` at phone widths) |

I did not run the full backend or frontend suites.

**Acceptance criteria**

| AC | Evidence |
| --- | --- |
| AC1 | e2e against the real backend: new password `200`, old `401`. The mail itself is covered with a recording sender. |
| AC2 | `PasswordResetService.request` decides from the address shape and configuration, then starts one unawaited job. `PasswordResetTimingSpec` passed. |
| AC3 | Expired, used, invalid and missing links each have their own state and "Request a new link" (e2e, both themes, 375 and 1280). |
| AC4 | e2e: two sessions, both `401` after the reset. |
| AC5 | e2e: `mfaRequired` after the reset, enabled state and replay step unchanged. |
| AC6 | Only the sha256 is stored. `PasswordResetLogSpec` passed. |
| AC7 | `consumeResetPassword` deletes the tokens in the same transaction, after counting the families. Revocation, grants and lock specs passed; e2e: own token `401`, another user's `200`. |
| AC8 | Copy is on the page before and after the submit and in the notice mail. The audit row holds three counts. |

**The request counter matches the limiter**

- `RateLimitDirective` sends a request with no session cookie and no PAT to the per-address budget. It never touches a user bucket.
- Live probe: 200 calls without a cookie all got `200`. With a session cookie, calls 1-120 got `200` and call 121 got `429`. Afterwards 20 more anonymous calls got `200`.
- It cannot hide real per-user load. The exemption is one exact path, and only when the cookie is absent. A signed-in call stays charged, an unreadable request stays charged, and the uncharged number is printed.
- A stale cookie is charged although the backend would not charge it, which errs on the safe side.
- Reading a report before `settle()` throws. Every reader in `e2e/` settles first.
- `MAX_WINDOW_TARGET` is still 90 and `RATE_LIMIT` still 120.

**The merge**

- `IpLimitPolicy.scala` holds both budgets, each with its own variable, default and window.
- `/reset-password` is in `tokenPages.json`, `firebase.json` and both route pattern lists. `/forgot-password` is in the route patterns only, which is right because it carries no token.
- Dev shell, by `curl`: `no-referrer` on `/reset-password`, also with a slash and query; `strict-origin-when-cross-origin` on `/forgot-password`.
- V161 is still free on `origin/main`.

**Not re-run: the production-build specs.** My rules allowed servers only through `start-servers.sh`, and those specs need
the backend started another way. I read the raw log `c6b-prodbuild2.raw`: 22 passed, with no policy violation on either
page in light or dark. It was written four minutes before the merge commit. The evaluator reports the same result at this head.

**Design.** I looked at sign-in, forgot (sent, 429) and reset (ready, expired) across light, dark, phone and desktop. They
reuse the existing auth card, fields and buttons and match the sign-in page.

### Verdict: REFUTE

### Change Requests

1. `.claude/skills/helio-api-contract/SKILL.md:57` points readers to `frontend/src/hosting/noReferrerPages.ts`. The merge
   deleted that file. Name `frontend/src/hosting/tokenPages.json` instead.
2. `frontend/src/hosting/hostingHeaders.test.ts:148` ("still answers %s with the app shell"): add `/reset-passwords` and
   `/reset-password/extra`. The deleted `noReferrerPages.test.ts` asserted that the service worker does not exempt these
   paths, and no test does now. The current pattern is correct, so this restores a guard and does not fix a bug.

After these two edits, rerun frontend jest, Prettier and the check scripts. If nothing else changes, no backend or e2e
rerun is needed.

### Non-blocking notes

- The shell group at 1280x800 sits exactly at its target (90 of 90), so one more request there will fail it.
- `e2e/hel1579-*-layout-and-accent.spec.ts:44` and `-selection-and-sweep.spec.ts:43` call `settle()` a second time after
  the report was already read. The second call does nothing useful.
- `IpRateLimitConfigSpec` does not cover the default or override of `AUTH_PASSWORD_RESET_IP_LIMIT` (also in evaluation-7).

### State left behind

Servers stopped, both ports free, no JVM of mine running. The probe user was deleted by exact id, and the lane database
holds only the system user. No code was changed.
