## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed commit: `84eda612569f6bfe8f7ac731202234e281a5888f`. Base resolved live: `b2e69a26ed0d3fd008f9602a514364af420b568a`
(origin/main, already merged in). PR 1506 has the same head.

### What I verified (with evidence)

**What changed since the earlier CONFIRM (`acf66a7e9`).** `git diff acf66a7e9 HEAD` outside `openspec/` lists only
`package-lock.json` and `frontend/package-lock.json`, both from the merge of main. No source, test or e2e file differs. The one
edited spec sentence now names `/api/auth/login` in the draft scenario's exclusion list, which matches the interceptor.

**Acceptance criteria, from my own reading of the diff**

| AC | Evidence |
| --- | --- |
| Only `401` clears auth; `429` waits `Retry-After`, bounded; `5xx` and network back off | `sessionCheck.ts` `judge`, `waitBeforeAttempt`, `MAX_ATTEMPTS`, `MAX_TOTAL_WAIT_MS`; `authSlice.ts` `rehydrateAuth` |
| Loading state while unresolved, never the login form | `ProtectedRoute.tsx`; e2e asserts no `/login` visit and no `#email` |
| Unit tests for `401`, `429`, `5xx`/network, `200` | `sessionCheck.test.ts`, `sessionCheck.supersede.test.ts` |
| Other callers fixed or listed | PR sweep table. I searched every `clearAuth` dispatch, every reader of `auth.status` and every backend `401` producer, and found no unlisted caller that turns a non-`401` into a sign-out |

**Run on this head**

- `e2e/hel1577-session-check-failure.spec.ts`: `5 passed (41.3s)`, exit 0; its five users were deleted by the spec.
- My own browser probe, `/api/auth/me` answering `503`, at 390 and 1280 px, light and dark: exactly 5 attempts, then the error
  state on the unchanged URL, hint kept, no horizontal scroll, no page errors. Retry against the real backend with no cookie: one
  request, `/login`, hint removed.
- Not repeated: full jest, `sbt testFull`, and the real-backend scenarios in `skeptic-final-1.md`. The code is identical to the
  commit they ran on. PR CI was still running when I wrote this; nothing had failed.

**Design judgment.** I viewed the error state (390 light, 1280 dark) and the slow state (390 dark, 1280 light). Both use the shared
`PageStatus` and `Spinner` and tokens only. They are centred, readable in both themes, and wrap cleanly at 390.

**Synced specs.** All seven changed requirements in `openspec/specs` are identical, character for character, to their deltas. The
only other edits are blank lines. `openspec validate --specs --strict`: 605 passed, 0 failed. No stale "any failure signs out" text
remains in the specs. All tasks are ticked.

**PR body.** The claims match the code and the committed evidence, except the two small ones below. It discloses the red-evidence
and `sbt` caveats, and that a real Google sign-in was not tested.

### Verdict: CONFIRM

### Non-blocking notes

- PR body and `measurements.md`: the unfixed median is given as 1174 ms. The 12 listed values give 1177.5 ms. The conclusion (no
  added delay) holds.
- PR body: "Each guard was also removed to confirm that a test fails" is slightly too strong. `evaluation-2.md` records that reducing
  `(retrying && checking)` to `retrying` in `ProtectedRoute.tsx` fails no test. That guard affects at most a frame of display.
- Archived `design.md`, Executor Notes: "`rehydrateAuth` reads `mfaChallenge` and `status` through `getState`" is out of date. Cycle 2
  removed that, and D5 describes the current rule.

Cleanup: my servers on 7009 and 9916 are stopped, and my browser is closed.
