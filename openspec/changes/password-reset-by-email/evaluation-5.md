## Evaluation Report — Cycle 5 (evaluation-5.md)

Reviewed head: `0a5b66de726d7892de3f43e5e47dae34435ee3ec`. `origin/main` has no commits the branch lacks. Scope: change requests 1 to 4 of evaluation-4.

All four change requests are resolved and every gate I ran is green.

### Phase 1: Spec Review — PASS

Issues: none. Task 3.6 is now true: no touched source file is over 400 lines. The design change in this round only records that connector completion links are kept.

### Phase 2: Code Review — PASS

1. **e2e split: resolved.** The specs are 276 and 134 lines, with 69 lines of shared helpers. Every test title of the old file is in the new ones, and every line of the old test bodies is still there. Only the helper declarations, now exported, and the header comment changed.
2. **Unguarded token insert: resolved.** `ApiTokenRepository.create` is gone. The only insert into `api_tokens` left in production code is the session-guarded one. `DraftPreviewLimiterAuthSpec` inserts its row by SQL and passes.
3. **Notice mail: resolved.** The reset URL follows the reset instruction, and the share-link advice comes after it. The spec asserts that order.
4. **Family lock: resolved.** Each lock was removed on its own, and each removal turns only its own test red. I read the two recorded runs and did not repeat them.

| Lock removed from | Recorded failure | Right reason |
| --- | --- | --- |
| create | 500 instead of 201; the rotate test stays green | yes: the reset overtakes the create and deletes its token |
| rotate | deadlock detected between the two `api_tokens` deletes, on `mcp_refresh_families`; the create test stays green | yes: the deadlock D6 describes |

**Does the reset-shaped SQL transaction prove the point?** Yes. The family write goes through the real route and repository, and that is where the lock under test is. The SQL stands in only for the other side. It takes the user row `FOR UPDATE` and then deletes the tokens, the same order as `EmailLinkTokenRepository.consume` and `consumeResetPassword`. The statements it leaves out touch links, sessions, challenges and login attempts, which a family write does not lock. The real route is covered by `PasswordResetRevocationSpec`.

The limit: this spec would not notice if the real reset changed its own order. `PasswordResetRevocationSpec` covers part of that, because deleting families first turns it red.

**Gates, all run by me at this head**

| Gate | Result |
| --- | --- |
| Backend: auth, mcp and hook routes, auth services and persistence, `api.http`, API tokens, audit instrumentation, `DraftPreviewLimiterAuthSpec` | 84 suites, 825 passed, 0 failed, 1 canceled (opt-in) |
| Root jest, including helio-mcp | 1378 passed |
| Frontend jest | 12864 passed |
| lint, typecheck, format, frontend build on Vite 8.1.7 | clean |
| All 32 non-selftest `check:*` scripts | clean |
| e2e: hel1716, hel1715, auth-cookie | 47 passed |

The full backend suite was not run in this round, as requested. It was green at `b1844bcde`; the production changes since then are the removed method and the mail text.

### Phase 3: UI Review — PASS

No page changed since evaluation-4. The e2e run covers the reset and request pages in both themes at 375 and 1280 px on the new Vite.

### Overall: PASS

### Non-blocking Suggestions

- `McpRefreshFamilyResetLockSpec.scala`, `interleave`: `Thread.sleep(800)` assumes the reset has reached its lock by then. On a slow machine the test could pass without the overlap. It cannot fail wrongly. Polling `pg_stat_activity` for the waiting reset, as `PasswordResetRevocationSpec` does, removes the assumption.
- Same file: `rotated should be < 500` could assert the exact answer of a replay.
- Still open from evaluation-4: the README line about a reset ending an MCP connection, the missing space at `EmailVerificationConfirmRoutesSpec.scala:177`, and the long header line in V161.
