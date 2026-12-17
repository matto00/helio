## Evaluation Report — Cycle 4 (evaluation-4.md)

Reviewed commit: `6c8575f3e188c9c6114909a721c8567fd703bd3f`, only what changed since `3f3f8f726`. Live review base: `a0e7e124df8e54560bcf19774605bf895de66bfa` (no `git fetch` was run by me).

All four change requests are resolved. One new sentence in the rollback step is wrong, but following it is safe, so it does not block.

### Phase 1: Spec Review — PASS

**Change request 1, rollback.** Fixed in both copies. I tested it in Chromium with the built worker and a local server that changes a marker header:

| Step | Header an installed user gets |
|---|---|
| Today | report-only |
| Enforce, header change only | report-only (stale) |
| Enforce with changed `app.html` | enforced |
| Roll back, keep that `app.html` (the old advice) | **enforced (stuck)** |
| Roll back, `app.html` reverted to the file from before enforcing | report-only |
| Roll back, new `app.html` content | report-only |

This confirms the correction, and item 5. It also shows that the parenthesis "(reverting to the earlier file keeps an old revision and does not work)" is **false**: when the enforcing worker activates, it deletes the earlier copy, so the reverted file is fetched again with the new headers. The advice around it (make a new change) works, so the cost is at most one unneeded edit. See the first suggestion below.

**Change request 2, `REPORT_ONLY`.** Both copies now match what I measured in cycle 3, and they list changes (a) to (d). The selftest case they name exists.

**Change request 3, tests.** With an enforced `firebase.json`, exactly the two named test files fail in the hosting and landing folders, whether the Report-Only header is kept (15 failures) or removed (20). Restored.

**Change request 4.** The ticket id is HEL-837.

The two copies agree. The script comments, D5, D10, the proposal and the spec delta no longer repeat the wrong advice.

**Merge.** `CLAUDE.md` is identical to origin/main's. This branch had added two entries to it. The endpoint entry is in `.claude/skills/helio-api-contract/SKILL.md` word for word, and the `CSP_REPORT_IP_LIMIT` row is in `.claude/skills/helio-env-vars/SKILL.md` with only its padding changed. Nothing else in the two skill files differs from origin/main.

### Phase 2: Code Review — PASS

- `CspReportRoutes.scala` has no difference when whitespace is ignored. `check-hosting-headers.mjs` changes comments only.
- The three minor points are done. With the report budget sharing the Google start key (M4), the separation test now fails too, not only the config test. Restored.
- Affected specs (tree spec, rate limit, report routes, sanitizer and logger, log filter): 115 of 115.
- hosting-headers check and selftest, format:check, lint, e2e types, openspec, scala-quality, frontend build: pass.
- Not repeated, as agreed: the full backend, jest and e2e suites.

### Phase 3: UI Review — N/A

The only frontend-facing change is a comment in an e2e spec.

### Overall: PASS

### Non-blocking Suggestions

- MINOR: in item 8 of `docs/deployment.md` and `design.md`, delete "(reverting to the earlier file keeps an old revision and does not work)". The rest of the sentence can stay. A plain revert of the enforcing release, `app.html` included, does reach installed users. If it is not corrected now, HEL-2167 should do it.

### Addendum: cc2ac2155

Reviewed commit: `cc2ac2155c48af9c20389897e3f5315011c8bdef`. **Overall: PASS.**

- `git diff 6c8575f3e cc2ac2155` has three files: this report, committed as I wrote it, and the two copies of the guide.
- In `docs/deployment.md` and `design.md` the only change is the deleted parenthesis "(reverting to the earlier file keeps an old revision and does not work)". This resolves the suggestion above. The two copies still agree, and the remaining sentence is safe to follow.
- No code, test, config or script differs, so the cycle 4 results still apply. I ran no tests or servers for this addendum, only a Prettier check of the two files, which passes.
