## Evaluation Report — Cycle 6 (evaluation-6.md)

Reviewed head: `54b5d479cb8359ddd507a789a03f974a7f857f56`. Scope: the e2e request counter fix.

The fix is correct and the shell group is back at 90. **The branch no longer merges cleanly:** `origin/main` gained `6b17fc47f` (HEL-1859) during this review. See "Before the merge".

### Phase 1: Spec Review — PASS

- Outside `openspec`, `git diff 0a5b66de7 1781dbf0b` is empty, so the squash and the archive changed no code. `54b5d479c` touches only files under `e2e/` and its evidence.
- No product code changed since cycle 5. That verdict still holds at this head.

### Phase 2: Code Review — PASS

**The rule**

| Point | Finding |
| --- | --- |
| Uncharged only without the cookie | Yes. I ran the real counter code in a browser: signed out, `/login` and `/forgot-password` give 2 uncharged; with a `helio_session` cookie, `/forgot-password` gives 2 charged. The page counter and the context counter agree. |
| No race with the report | Yes. `report()`, `describe()`, `line()` and `firstChargedAt()` throw while a cookie read is pending, so a missing `settle()` fails loudly. |
| Unreadable request stays charged | Yes, by reading the code: the rejection branch leaves the entry charged. No test covers it. |
| No other request changes class | Yes. Only the exact availability path is looked at; the new spec covers `/api/auth/me`, the login POST and a look-alike path. |
| Target 90 and limit 120 | Unchanged. |
| Uncharged is printed | Yes, in `describe()` and `line()`. |

**The proofs**

- Red 92, green 90 with 2 uncharged, and 91 failing with one extra signed-in request: the recorded output shows each. I reproduced the green run, not the two red ones.
- The table shows exactly 2 newly uncharged in every page-counter row and 0 in every context-counter row.
- **Does the page-timing explanation hold?** Yes, but the size is understated. The text says 1 or 2. Next to the expected change of 2, three "empty" rows moved by 4 more, and one 820/900/1100px row moved by 4 the other way. My runs, all with the new rule, show the same spread with nothing changed between them:

| Test | Totals in my runs | Executor, after |
| --- | --- | --- |
| hel2120 empty state, all four groups | 32 to 34 | 30 |
| hel1579 at 820/900/1100px | 64 to 68 | 68 |
| hel1579 at 1280x800 | 24 and 26 | 24 |
| hel2109 gap, context counter | 58 | 60 |

In the empty-state runs the moving part is mostly `GET /api/dashboards/:id/panels` (4 to 6 calls). The uncharged number was 2 in every one of my page-counter runs. The rule can only move availability calls, so it cannot cause the rest.

**Every reader settles first**

- I checked every `report()`, `describe()` and `line()` call in `e2e/`. Each has an awaited `settle()` before it.
- After a failed test: the `afterEach` hooks, the `finally` blocks of hel1791 and `FormStack.dispose()` all settle first. `dispose()` reads again after closing the contexts, but everything recorded was settled before that.
- `settle()` does not hang. In the probe it returned within 1 ms for a request that is never answered, an aborted one, and a page closed early.

**Gates, all run by me at this head**

| Gate | Result |
| --- | --- |
| Shell group 1280x800, light and dark | 2 passed, 90 charged and 2 uncharged each |
| hel1716 (with the counter spec) and hel1715 | 44 passed |
| Sample: hel1579 layout, hel1585, hel1791, hel1819, hel2113, hel2120 desktop | 34 passed |
| hel1579 layout and hel2120 desktop, repeated twice | 28 passed |
| Root and frontend jest | 1378 and 12864 passed |
| lint, typecheck, format, 32 `check:*` scripts | clean |

hel1791, hel1819 and hel2113 use the context counter.

### Phase 3: UI Review — N/A

No UI file changed since cycle 5.

### Before the merge

A trial merge of `origin/main` (HEL-1859, security headers) conflicts in five files: `backend/src/main/scala/com/helio/services/ratelimit/IpLimitPolicy.scala`, `frontend/src/hosting/useNoReferrer.ts` and its test, `frontend/src/landing/shellRoutingPlugin.ts`, and `frontend/src/pwaConfig.ts`. They include product areas of this ticket: the per-address limits and the no-referrer rule of the reset page. This PASS covers `54b5d479c` only. The merged head needs its own check of the reset routes' address limits, and of the referrer and content policy on `/reset-password` and `/forgot-password`.

### Overall: PASS

### Non-blocking Suggestions

- `evidence/cycle6-5-counter-table.txt`: change "1-2" to "up to 4".
- The shell group sits exactly at its target of 90, as on main. One more signed-in call on that path turns CI red again.
- `e2e/hel1716-api-counter.spec.ts`: add a request whose `allHeaders()` rejects, to pin that it stays charged.
