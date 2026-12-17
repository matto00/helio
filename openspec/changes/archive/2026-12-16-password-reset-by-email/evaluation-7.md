## Evaluation Report — Cycle 7 (evaluation-7.md)

Reviewed head: `e94e1d2ef5a7947dd019af895c0d31a5b5b0485a`. Scope: the merge of `origin/main` (`6b17fc47f`, HEL-1859).

The merged code is correct, nothing of HEL-1859 was lost, and every gate I ran passed. It fails on two small leftovers from deleting our duplicate page list: the API contract skill still points at the deleted file, and two assertions went with its test. Both are short edits to a doc and a test; no product code needs to change.

### Phase 1: Spec Review — FAIL

| Point | Finding |
| --- | --- |
| `IpLimitPolicy.scala` | Both budgets kept, each with its own variable, default and window. Case class order matches the constructor list. |
| Routes tree | Against main, the only difference is `passwordResetRoutes.routes` in the `auth` prefix. The CSP report route is untouched. 396 lines. |
| The two skills | No HEL-1859 entry lost. **The password-reset entry in `helio-api-contract` still names the deleted `frontend/src/hosting/noReferrerPages.ts`** (change request 1). |
| READMEs and specs | The auth README points at `tokenPages.json`. The security-headers spec now names password reset. |
| HEL-1859's shared files | `useNoReferrer.ts`, its test, `shellRoutingPlugin.ts` and `pwaConfig.ts` are identical to main. |
| HEL-1859's `firebase.json`, spec and fixture | Only additions. |
| `/reset-password` | In the token page list, `firebase.json` and both route pattern lists. |
| `/forgot-password` | In the route patterns only, so it is an ordinary route. |
| Our duplicate list | The file and its test are gone. The only leftover mention I found is the skill line above. |

### Phase 2: Code Review — FAIL

**Gates, all run by me at this head**

| Gate | Result |
| --- | --- |
| Backend: auth routes, security and CSP, http, rate limit, API tree, MCP routes | 97 suites, 994 passed, 0 failed, 0 canceled |
| Root jest | 1378 passed |
| Frontend jest | 12918 passed |
| Lint, typecheck, format, build, every non-selftest `check:*` script, the hosting-headers selftest | clean |

This was the backend selection asked for, not the full suite.

**Assertions of the deleted `noReferrerPages.test.ts`**

| Old assertion | Now |
| --- | --- |
| The list is exactly the expected pages | Replaced: every token page needs a hosting block and a route, and every no-referrer block needs a token page |
| Hosting rule sends `no-referrer` | Replaced, and now also with a trailing slash |
| Dev shell: page, `?x=1`, and not `/reset-passwords` | Kept in `verifyEmailHeaders.test.ts` |
| Denylist matches the page and `?x=1` | Replaced, and now also with a trailing slash |
| Denylist does not match `/reset-passwords` or `/reset-password/extra` | **Lost.** HEL-1859's negative cases only include `/verify-emails`. I ran the pattern on both paths and it matches neither. |

**The two address limits together**

- `CspReportIpLimitApiTreeSpec` and the reset limit test both go through the assembled `ApiRoutes`, and both passed.
- I also ran the real backend with one trusted proxy hop and forwarded addresses. The 11th reset request got 429 with `Retry-After`, and so did the 21st CSP report.
- Spending one budget did not affect the other, in either order. A third address was not limited.
- No automated test checks that these two budgets are independent of each other.

### Phase 3: UI Review — PASS

| Check | Result |
| --- | --- |
| Dev e2e: hel1716, hel1715, hel1859, auth-cookie | 56 passed |
| Production build project | 22 passed |
| CSP violations, light and dark | None on the forgot page, or on the reset page when ready, done and refused |
| Referrer policy in the production build | The route header test covers both pages and passed. The jest hosting test asserts `no-referrer` for the reset page. |
| Referrer policy in the dev shell, by `curl` | `no-referrer` on `/reset-password`, with a query and with a trailing slash; `strict-origin-when-cross-origin` on `/forgot-password` |
| Shell group, all six sizes and themes | 86 at 375 and 390, 90 at 1280x800, 2 uncharged each, no 429 |

The shell group is exactly at its target of 90 at 1280x800, so the next added request will fail it.

### Overall: FAIL

### Change Requests

1. `.claude/skills/helio-api-contract/SKILL.md:57`: replace `frontend/src/hosting/noReferrerPages.ts` with `frontend/src/hosting/tokenPages.json`. The merge deleted the file the line points to. The auth README was updated; this line was missed.
2. `frontend/src/hosting/hostingHeaders.test.ts`, "still answers %s with the app shell": add `/reset-passwords` and `/reset-password/extra` to the list. The deleted test asserted both, and nothing does now.

### Critical Path

Make the two edits, then run the frontend jest suite, Prettier and the check scripts. No backend or e2e rerun is needed if nothing else changes.

### Non-blocking Suggestions

- `backend/src/test/scala/com/helio/services/ratelimit/IpRateLimitConfigSpec.scala`: add the default and the override of `AUTH_PASSWORD_RESET_IP_LIMIT`. The other five budgets have both there; ours has neither.

### State left behind

`origin/main` had no commit beyond this head when I checked after the gates. Servers stopped, both ports free, one system user in the lane database. This report is uncommitted.
