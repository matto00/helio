## Evaluation Report — Cycle 8 (evaluation-8.md)

Reviewed head: `e84f2b74ff0b855015f5644fe6774962d000179e`. Scope: `git diff e94e1d2ef HEAD`.

Both change requests from `evaluation-7.md` are met. No product code changed, so the backend and e2e results of cycle 7 still stand.

### Phase 1: Spec Review — PASS

- **Change request 1, the skill:** line 57 of `helio-api-contract` now names `frontend/src/hosting/tokenPages.json`. The rest of the sentence is true.
- **Change request 2, the test:** `/reset-passwords` and `/reset-password/extra` are in the "still answers %s with the app shell" list.
- **Rest of the diff:** two lines in `docs/deployment.md`, one line in the archived `tasks.md`, two review reports and one evidence file. `evaluation-7.md` was committed unchanged.
- The `docs/deployment.md` edits are right: password reset joins the list of token pages, and `/reset-password` joins the production check that expects `no-referrer`.

**Leftover search.** I searched the folders named in the brief and read every `no-referrer` and token-page statement in the docs, specs, skills and READMEs.

- No use of `noReferrerPages`, `NO_REFERRER_PAGES` or `NO_REFERRER_PATHS`, of our old `firebase.json` form, or of the old wording I searched for.
- Every list of token pages includes `/reset-password`.

### Phase 2: Code Review — PASS

| Gate, run by me at this head | Result |
| --- | --- |
| Frontend jest | 1265 suites, 12920 passed (2 more than cycle 7) |
| Lint, typecheck, Prettier, build, every non-selftest `check:*` script | clean |

**Widening, repeated by me.** With the `/reset-password` denylist pattern changed to `^/reset-password`, exactly the two new cases failed and 49 passed. I restored `tokenPages.json` and its checksum matches the original. This agrees with the recorded evidence.

### Phase 3: UI Review — N/A

No UI behaviour changed. Backend and e2e were not run, as instructed.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `.claude/skills/helio-api-contract/SKILL.md:57`: "the page list is the one entry in `tokenPages.json`" reads as if the list has one entry. "its entry is in `tokenPages.json`" is clearer.
- Still open from cycle 7: `IpRateLimitConfigSpec` does not test the default or the override of `AUTH_PASSWORD_RESET_IP_LIMIT`.
