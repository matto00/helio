## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: e46758e373ffd89b29ed105cb7dcd49cfd7f2e90. Base resolved live: b781a193998cf12d126e1e9150fa253191a1c8f9.
Working tree at review time: the only change is uncommitted `openspec/changes/split-mcp-http-client/design.md` (the "Amendment" section).

### Phase 1: Spec Review — FAIL

The code matches the plan and the ticket, apart from the defaultDeps deviation, which is justified (see below). The failure is in the planning artifacts: at the reviewed HEAD they still describe a defaultDeps move that never happened.

- AC "no behaviour change, suites pass unchanged from repo root": PASS. My own runs from the repo root (`nice -n 19 npx jest helio-mcp/ --maxWorkers=3`) gave base 86 files / 933 tests and head 86 files / 933 tests, all passing. The per-file counts are identical between the two runs, and identical to `evidence/before.txt` (compared mechanically from jest `--json`). For the base run I restored the base `httpClient.ts`, removed the two new files, ran the suite, then put them back with `git checkout HEAD --`. sha256 matched afterwards.
- AC "each new module under the size guideline": PASS. `httpErrors.ts` 125 lines, `httpAttempt.ts` 138 lines, `httpClient.ts` 379 (was 603; at most 400 per design D4).
- Ticket scope: PASS. `git diff b781a1939...HEAD --name-only` outside openspec lists only `helio-mcp/src/httpClient.ts`, `httpErrors.ts` and `httpAttempt.ts`. No test, `src/testing`, script, config.ts, httpConfig.ts, helioApi.ts or README edits.
- Tasks: all marked done, and they match the implementation.
- defaultDeps amendment: justified. `helio-mcp/src/requestPathGuard.test.ts:93-95,160-165` pins `httpClient.ts` as one of exactly three `fetch(` files, and says its only `fetch(` is the default fetchImpl. Moving `defaultDeps` would require editing that guard, which C2 forbids. Keeping it in `httpClient.ts` is the conservative choice and changes no behaviour.
- Constraints C1-C4 (workflow-state): honoured. Details are in Phase 2.
- **Planning artifacts reflect final behaviour: FAIL.**
  - The amendment that records the defaultDeps deviation is uncommitted. At HEAD, design.md D2 (line 35) still says "`defaultDeps` moved verbatim". Planner Notes (line 100) still say defaultDeps becomes an `httpAttempt.ts` export.
  - `proposal.md:13` still lists "the default production deps" among what moves to `httpAttempt.ts`.
  - The amendment exists only in the working tree, so archive or squash would lose it.

### Phase 2: Code Review — PASS

Gates (my own fresh runs, from WORKTREE_PATH; root `node_modules` was absent, so I ran `nice -n 19 npm ci` first):
- `npm run check:helio-mcp-types`: exit 0.
- `eslint --max-warnings=0` on the three changed sources: exit 0.
- `prettier --check` on the three sources and the change dir: clean.
- The frontend/backend gate sets do not apply: no `frontend/**` or `backend/**` files changed.

Verbatim moves (mechanical diff against `git show b781a1939:helio-mcp/src/httpClient.ts`):
- Base lines 55-170 compared with `httpErrors.ts:10-125`: IDENTICAL. That covers the six classes, `describeCause` and `pathOf`, with the HEL-1904 chokepoint intact.
- Base lines 461-548, de-indented by 2, with `this.deps`→`deps`, `this.displayBaseUrl`→`displayBaseUrl`, `this.readErrorBody`→`readErrorBody` and `private async`→`export async function`, compared with `httpAttempt.ts:39-129`. The only differences are the added leading `deps` and `displayBaseUrl` parameters, exactly as D2 specifies.
- `readErrorBody` (base 582-589) compared with `httpAttempt.ts:131-138`: identical apart from method→function.
- `ErrorBody`, `HelioRequestInit`, `HelioHttpClientDeps` and `CANCELLED_MESSAGE`: identical apart from the added `export` keywords.
- `grep 'this\.' httpAttempt.ts`: empty. Neither new module imports `httpClient`, so there is no cycle.

Export set:
- Runtime exports of `httpClient.ts` are unchanged: all six error classes plus `HelioRequestUrlError`, `HelioHttpClient`, `LONG_REQUEST_TIMEOUT_SECONDS`, `RATE_LIMIT_WAIT_BUDGET_MS`, `runWithRateLimitScope` and `isInRateLimitScope`.
- Type exports are unchanged: `HelioRequestInit`, `HelioHttpClientDeps`, `HelioRequestOptions`.
- `ErrorBody`, `defaultDeps` and `CANCELLED_MESSAGE` are not re-exported.
- Re-export preserves class identity.

No "credential" (case-insensitive) in the three files.

Red proof (C3), re-run by me against the unedited suites. Each mutation was reverted with `git checkout HEAD --`, and sha256 of all three sources was verified after the revert:
- (a) `httpErrors.ts` `super(scrubUrlUserinfo(message, url))` → `super(message)`: `userinfoRedaction.test.ts` 6 failed / 10. Matches `evidence/red-masking.txt`.
- (b) both `if (abortError) throw abortError;` lines deleted: `httpClient.bodyRead.test.ts` "own timeout" and "own cancel" fail, 2 failed / 7. Matches `red-own-abort.txt`.
- (b') inner check only: 7/7 pass. This confirms the recorded equivalent-mutant reasoning.
- (c) timer callback → `() => {}`: `httpClient.timeout.test.ts` 5 failed / 26 (jest timeouts, as recorded). Matches `red-timeout.txt`.

DRY, modularity, types, error handling: unchanged from base by construction (verbatim). No dead code, no TODOs.

### Phase 3: UI Review — N/A

There are no UI-affecting files. Per the orchestrator's instruction, I started no servers and used no browser.

### Overall: FAIL

### Change Requests
1. Commit the working-tree `design.md` Amendment section. It is currently uncommitted, so HEAD e46758e37 does not contain it.
2. Make the planning artifacts consistent with the shipped code:
   - `openspec/changes/split-mcp-http-client/proposal.md:13`: drop "the default production deps," from the list of what moves to `httpAttempt.ts`, or add a note that it stays in `httpClient.ts`.
   - `design.md:35` (D2 bullet "`defaultDeps` moved verbatim") and `design.md:100` (Planner Notes naming `defaultDeps` as an `httpAttempt.ts` export): strike or annotate them with "superseded by Amendment".
   - Do not change any source file.

### Non-blocking Suggestions
- `evidence/exports.txt` cites `HelioRequestOptions` at "line 118". It is at `httpClient.ts:117`.
- Follow-ups for triage, not this ticket:
  - The redundant inner own-abort check in `attemptOnce` (`httpAttempt.ts:90`), an equivalent mutant.
  - `requestPathGuard.test.ts` pins a file name rather than a property.
