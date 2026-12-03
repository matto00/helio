## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `4689ee3a948940a09a54456571a2b175ee2db425` against base `2283ab5028ca04e39bf1f2c5b8a7370a0d69c541` (resolved live). The cycle-2 delta is commit `4689ee3a9`. I re-checked the cycle-1 code only where this commit touches it.

### Phase 1: Spec Review — PASS

Issues: none.
- **CR2 (spec divergence) is fixed.** `SpineRunStatus.tsx:37` is now `run.sseStale && (displayStatus === "queued" || displayStatus === "running")`, which matches the spec requirement "stale and displayed status queued/running".
  - New test: `SpineRunStatus.stale.test.tsx:39-49`.
  - I checked it live on the lane stack with the same scenario that failed in cycle 1 (run-events fetch failing, POST held). The chip reads `Queued… (reconnecting)` / `Run status: queued, live updates reconnecting` (3 attempts). After the POST is released it settles on `Snapshot replaced: 2 rows` / `Run status: succeeded`.
- design.md D5 now describes what shipped: no modifier class, and the marker includes a null stream status.
- tasks.md 6.2 is now accurate.
- files-modified.md is complete; it lists the draftMode knock-on and drops the reverted allowlist file.
- CONSTRAINTS: none are active.

### Phase 2: Code Review — PASS

Gates, my own fresh runs in WORKTREE_PATH. Everything passed:
- `npm run lint` 0, `npm run format:check` 0, `npm run typecheck` 0, `npm --prefix frontend run build` 0.
- `npm test`: root 121 suites / 1193 tests and frontend 966 suites / 11264 tests, all passing (3 workers).
- Hook checks: repo-integrity, e2e-types, spec-structure, openspec, scala-quality, e2e-evidence-paths, e2e-user-cleanup, no-credential-leak, eslint-ts-rules, tokens, schemas and test-temp-dir-hygiene all exit 0.
- sbt `-J-Xmx3g`: PipelineRunStreamHeartbeatSpec, PipelineRunRoutesSpec and SseReconnectGapProbeSpec, 3 suites / 59 tests, 0 failed. The heartbeat spec is the only backend file this commit changed; main code is unchanged since cycle 1.

Each cycle-1 CR, verified:
- **CR1 (file length): resolved.**
  - `sessionModuleStateAllowlist.ts` is back to 449 lines, its size on main. `PERMANENT_STATUSES` became an inline `[401, 403, 404].includes(...)` with the comment kept.
  - `PipelineMobileLayout.test.tsx`: 485 lines, against 486 on main.
  - `usePipelineDetailPage.analyze.test.tsx`: 407 lines, the same as main.
  - `PipelineDetailPage.test.tsx`: 3992 lines, against 3993 on main.
  - `PipelineDetailPage.draftMode.test.tsx`: 805 lines, the same as main.
  - No over-limit file grew. Every file this change created is under 400 lines (largest: `usePipelineRunEvents.reconnect.test.ts` at 341). CONTRIBUTING.md is 403 lines, but it is documentation, not a source file.
- **CR2: red evidence is genuine.** In a throwaway worktree I put the `sseInFlight &&` guard back. Result: 1 failed / 9 passed, the new null-status case, matching `red-cr2-null-status-marker.txt`.
- **CR3: resolved.**
  - The `runId` JSDoc at `usePipelineRunEvents.ts:24-26` now describes the watched-run, reconcile and dedup use.
  - The PipelineDetailPage.test.tsx comments (1533-1537, 1576-1578) now say the POST never settles, and why.
  - The analyze T4 comment is merged into the case's header comment.
- **CR4: resolved.** New case `usePipelineRunEvents.reconnect.test.ts:192-210`. Deleting `attempt = 0` gives 1 failed / 30 passed, that case, matching `red-cr4-backoff-reset.txt`. I also re-ran the 404-permanent mutation against the inlined check (`[401, 403]`): it still goes red (1 failed).
- The throwaway worktree has been removed (`git worktree list` shows no straggler).

Ruling on the draftMode knock-on (`PipelineDetailPage.draftMode.test.tsx:451`, `"Run status: queued"` → `/^Run status: queued/`): **justified, not a hidden weakening.**
- That test mocks the service layer but not `fetch`, so the run-events connect in jsdom always fails. Since CR2, a failed stream with redux `queued` correctly carries the reconnecting suffix.
- The test is about draft-mode Save & run: redux `queued`, Save and Discard disabled while the save is open. It is not about stream state, which `SpineRunStatus.stale.test.tsx` covers.
- The exact redux check on the line before (`runStatus` is `"queued"`) stays.
- The anchored regex still rejects any other status. The only thing it now allows is the suffix, and that suffix is an artifact of the unmocked environment.

Non-blocking items from cycle 1:
- **e2e comment:** now accurate.
- **`waitForResponse`:** now matches D6's wording. It is registered before the click, and its predicate uses `runEventsRequests >= 2`, which is still 1 when the fulfilled first response arrives. It also asserts status 200.
- **`withServer` unbind:** the helper unbinds in `finally`.

Issues: none blocking (see suggestions).

### Phase 3: UI Review — PASS

Lane stack via `start-servers.sh` (7075/9982, lane DB `helio_hel1643`), stopped with `stop-servers.sh`. I created one throwaway user and deleted it by exact id with `buildUserDeleteSql`; 0 rows remain.
- `e2e/hel1643-run-events-reconnect.spec.ts`: 3 of 3 passed (workers=1).
- Related: `hel1631-draft-mode` plus `hel1579-pipeline-spine-layout`, 24 of 24 passed (workers=2).
- The CR2 live check is under Phase 1 above.
- Chip size and layout are unchanged since cycle 1, which checked all breakpoints. The text is the same length as the running variant, so no new overflow is possible.
- Console: only the pre-existing schedule `404` for a pipeline with no schedule.

### Overall: PASS

### Non-blocking Suggestions
- `PipelineRunStreamHeartbeatSpec.scala:84-95, 98-131`: the test bodies inside `withServer { (registry, port) => ... }` were not re-indented, so the closing `}` lines sit at the outer level. The repo has no scalafmt, so nothing enforces it, but indenting the bodies one level would read better.
