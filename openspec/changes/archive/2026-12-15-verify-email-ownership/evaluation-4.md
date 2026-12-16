## Evaluation Report — Cycle 4 (evaluation-4.md)

Reviewed HEAD `4cff1e8bc18817a1b81d5d520bf7e2385e7f3259` against base `402e30e4e991a1c568c6be9e361444662ac1b898`, resolved
live and equal to `origin/main` at the end of the review. This is a re-review of source that moved after the cycle 3 PASS: the
merge of HEL-1577 (`e3258037c`) and `4cff1e8bc`, which changes `refreshCurrentUser.ts` and `VerifyEmailPage.tsx` and adds two
test files. I had read `skeptic-final-1.md` before writing this; the results below are from my own runs.

### Phase 1: Spec Review — PASS
The delta stays in scope: it adapts this ticket's two session readers to HEL-1577. No acceptance criterion changed.

### Phase 2: Code Review — PASS

**How the delta sits with HEL-1577**
- `refreshCurrentUser` captures the session epoch and drops an answer from an ended session, with the shared
  `dispatchIfSameSession`. It is needed: the epoch middleware gates thunk lifecycle actions, not a plain `setAuth` inside a thunk.
- `VerifyEmailPage` reads the auth status when the confirm answers. HEL-1577's retries can keep the session check running for
  longer, so the value captured at the click can be out of date.
- `getMeRequest` now has a 30 s limit, so the refresh that `send` waits for can no longer hang without end.
- A failed credential lookup on `send` is now `503` without a code. The client shows its message as an error and signs nobody out.

**Mutants** (each run alone, restored afterwards)

| Mutant | Result |
| --- | --- |
| epoch check removed from `refreshCurrentUser` | red: 2 tests (after a sign-out, after another account signs in) |
| status captured at the click, as before | red: 1 test (session known during the confirm) |

**Run by me at this HEAD**, after `npm ci`
- lint, format:check, typecheck, check:schemas, check:openspec, scala-quality, migration-versions, jest-shards, build: exit 0.
- `npm test`: root 134 suites / 1377 tests, frontend 1251 / 12778, all pass.
- Backend `services.auth.*`, `api.routes.auth.*`, `api.http.*`: 549 pass, 0 fail, 1 canceled.

**Carried over, not re-run**
- **The rest of the backend suite** (13176 pass in total, cycle 2; the packages cycle 3 touched were re-run then). This branch's
  backend source has not changed since cycle 3. HEL-1577's only production backend change is the failed-lookup branch of
  `AuthDirectives`, now `503` instead of `401`; its own spec is in the packages above. The merged whole suite was not run by me.
- **Cycle 2 and 3 backend mutants and the red-evidence comparison.** The code and file they concern are unchanged.

### Phase 3: UI Review — PASS
- e2e `hel1715*` and `hel1577*` on this HEAD: 30/30. They cover the banner and page states at 390 and 1280 in both themes.
- Carried over from cycle 2: `hel1574*` and `hel1585*` e2e and the live layout probe. No CSS or markup of this ticket changed
  since then. Widths 1100 and 768 were not checked separately in any cycle.

### Overall: PASS

### Non-blocking Suggestions
- The opposite race remains: if `/api/auth/me` was read before the confirm committed but answers after it, the store keeps the old
  state and the banner stays until a reload or a "Send link" press. The server state is correct.
- When the session check ends `unavailable` (new in HEL-1577), the verify page treats the visitor as signed out and offers
  "Sign in". The confirm itself still works.
- The comment in `refreshCurrentUser.ts` says the global interceptor handles a 401. The interceptor skips `/api/auth/me`
  (`httpClient.ts:47`), so a 401 there is ignored. The behaviour is fine; the stated reason is wrong.
- The suggestions in `evaluation-3.md` still stand.

### Merge condition to carry forward
V159 (HEL-2043) is still not on `origin/main`. If V160 deploys first, Flyway (no `outOfOrder`) fails at startup when V159
arrives. Check migration order as well as uniqueness right before merge.
