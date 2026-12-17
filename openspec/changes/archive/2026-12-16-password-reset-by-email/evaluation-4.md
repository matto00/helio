## Evaluation Report — Cycle 4 (evaluation-4.md)

Reviewed head: `b1844bcde237cac7b48137ee07770a25791962b0`. `origin/main` has no commits the branch lacks.

The revocation works and every gate is green. The verdict is FAIL on four small items: one file over the size limit, one method that only a test uses, one misleading sentence in the notice mail, and one lock that no test covers. None of them changes what a reset revokes.

### Phase 1: Spec Review — PASS

- AC7, AC8 and D6 are implemented as written. The reset transaction locks the user, spends the links, deletes sessions and challenges, counts the families and deletes the tokens, in that order.
- D6's credential table agrees with the code and the migrations. No other credential that acts for the user was found.
- `POST /api/tokens` is the only production path that creates a token. A PAT caller gets `403`, and a request whose session is gone gets `401` with no token and no `token.create` row.
- Every use of a token looks its hash up in the database (`AuthDirectives`, `confineScopedToken`, `RateLimitDirective`), so a deleted token is refused on the next request.
- helio-mcp: a code, access token or refresh token over a deleted PAT gives no access. The 5-minute cache only lets a stale token open `/mcp`; tool calls still carry the PAT to the backend.
- No text was found that still says tokens or connected apps survive a reset (frontend, privacy page, docs, skill files, helio-mcp, specs, backend comments). The privacy page says nothing about it either way.
- Task 3.6 is ticked but not true: it says every touched file is under 400 lines (see change request 1).

### Phase 2: Code Review — FAIL

**Cycle 3 change requests**

1. Audit race: resolved. The specs poll for their own audit row, and `PasswordResetConfirmRoutesSpec` delays every audit write by 1.5 s, so the old assertion is red on each run (`red-audit-race.txt`: "0 was not equal to 1").
2. `awaitIdle`: resolved. It now lives in test support, built on `InFlightJobs.count`.

**Mutations a to h** (read from the recorded evidence, not re-run)

| Mutation | Recorded failure | Right reason |
| --- | --- | --- |
| a no token delete | old token answers 200, audit count 0, forced failure not reached | yes |
| b no user filter | the other user's token answers 401 | yes |
| c delete outside the transaction | audit count 0; session gone although the delete failed | yes |
| d no session check | late create answers 201 | yes |
| e no user lock in create | deadlock detected, reset answers 500 | yes |
| f page warning removed | the jest test for the warning fails | yes |
| g families deleted first | deadlock detected on `mcp_refresh_families` | yes |
| h grants removed | permission denied for `mcp_refresh_families` | yes, for that grant |

In h the count fails first, so the run does not separately show that the `api_tokens` grant is needed. The grants spec does revoke both, so the green run depends on both.

**Gates, all run by me at this head**

| Gate | Result |
| --- | --- |
| Backend, 8 shards | 1174 of 1174 suites, 13383 passed, 0 failed, 16 canceled (opt-in) |
| Root jest, including helio-mcp | 134 suites, 1378 passed |
| Frontend jest | 1263 suites, 12864 passed |
| lint, typecheck, format, frontend build | clean |
| All 32 non-selftest `check:*` scripts | clean |
| e2e: hel1716, hel1715, auth-cookie, hel1585 route tour | 49 passed |

The checker selftests were not run; this change does not touch the checkers.

Issues: change requests 1 to 4.

### Phase 3: UI Review — PASS

- The reset page was viewed before the submit and after success, in both themes at 375 and 1280 px. There is no overflow, and the warning is above the form.
- At 375x560 the page before the submit scrolls by 30 px; everything stays reachable.
- The success views used a mocked confirm answer. The real confirm is covered by the e2e run.
- Console: only the expected `401` from the signed-out session check.
- Screenshots (persisted): `/home/matt/Development/helio/.concertino/runs/HEL-1716/evidence/.concertino/scratch/HEL-1716/eval4/` `before-375x800-dark.png`, `done-375x800-light.png`, `done-1280x800-dark.png`.

### Overall: FAIL

### Change Requests

1. **`e2e/hel1716-password-reset.spec.ts` is 451 lines.** This PR creates the file, and `CONTRIBUTING.md:24` says a change that pushes a source file past about 400 lines splits it in the same PR. Split it, for example into "using a reset link" and "asking for a reset link", with the shared helpers (`seedResetToken`, `useTheme`, `VIEWPORTS`, `THEMES`, `fixture`) in `e2e/support/`. Task 3.6 is true after that.
2. **`ApiTokenRepository.create` (lines 30-34) has no production caller any more.** Only `DraftPreviewLimiterAuthSpec.scala:37` uses it. It inserts a token without the session guard, so a later caller could bypass D6 by accident. Remove it, insert the row in that spec with SQL, and update the class comment that names `create`.
3. **The notice mail puts the wrong link after "review your share links:"** (`PasswordResetMessages.noticeBody`). The URL that follows is `/forgot-password`. Someone whose account was taken over reads it as the share-link page. Put the URL directly after the reset instruction and the share-link advice after the URL, and assert that order in the mail spec.
4. **No test covers the user lock in family create and rotate** (`McpRefreshFamilyRepository.lockUser`). D6 relies on it for the lock order, but a search of the specs found nothing that would fail without it. I did not run that mutation. Add one interleaving spec in the style of the token-create one (family create or rotate parked while a reset holds the user row), and record it red without the lock.

### Non-blocking Suggestions

- `helio-mcp/README.md`, "Revoking in Settings": add that a password reset ends the connection the same way.
- `EmailVerificationConfirmRoutesSpec.scala:177`: missing space in `val everything =appender`.
- `V161__password_reset_grants.sql`: the header sentence about `api_tokens` is one very long line.
- `pipeline_runs.triggered_by_token_id` has no index, so each deleted token scans that table inside the reset transaction. `DELETE /api/tokens/:id` already has this cost.

### Critical Path

This is past the normal last cycle. Change requests 1 to 3 are mechanical edits. Change request 4 needs one new spec. Recommendation: one short executor pass for these four, then re-run the auth and mcp backend specs, `DraftPreviewLimiterAuthSpec`, the hel1716 e2e specs, and the static checks. A full backend run is not needed again, because only change request 2 touches production logic and it removes unused code.
