## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `ffc81921153dc2bca0a49415c0758ee24edeb5b3` against base `2283ab5028ca04e39bf1f2c5b8a7370a0d69c541` (resolved live with `resolve-review-base.sh`).

### Phase 1: Spec Review — FAIL

The ACs are addressed. AC1 (reproduce) is in `repro-evidence.md` plus the raw `.txt` captures. AC2: the idle cut is server-side (Pekko's 60 s idle-timeout; on the direct path it is an ECONNRESET at 60.2 s), and the restart `502`s come from the dev proxy. Both are fixed or documented. AC3 (reconnect plus a stale state instead of a frozen one) is implemented and proven. D1–D7 are followed with the exceptions below.

Issues:
- **Spec divergence (pipeline-run-status-ui, "Run-status chip shows a reconnecting state").** The spec says: when the stream is stale and the *displayed* status is `queued`/`running`, the chip shows the reconnecting state. `SpineRunStatus.tsx:37-38` also requires `sseInFlight`. So a stream that drops before any event (sseStatus `null`) while redux shows `queued` reads a plain `Queued…`. I reproduced this live on the lane stack: run-events fetch failing (3 attempts, `stale` true), run POST held, chip `Queued…` / `Run status: queued` with no marker. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1643/evidence/.concertino/scratch/HEL-1643/eval/stale-null-status-no-marker-1100.png`. No test covers it: removing `sseInFlight &&` from `reconnecting` leaves all 9 `SpineRunStatus` tests green. See CR2.
- design.md D5 says the stale chip uses "a modifier class with existing tokens". None was added; the text and aria marker carry it. This is harmless, but design.md should say what shipped (non-blocking).
- `files-modified.md` leaves out `frontend/src/shared/session/sessionModuleStateAllowlist.ts` and describes most test files with a generic placeholder (non-blocking).
- CONSTRAINTS: none are active.

### Phase 2: Code Review — FAIL

Gates, my own fresh runs in WORKTREE_PATH. Everything passed:
- `npm run lint` 0, `npm run format:check` 0, `npm run typecheck` 0, `npm --prefix frontend run build` 0.
- `npm test`: root 121 suites / 1193 tests and frontend 966 suites / 11262 tests, all passing (3 workers).
- Hook checks: repo-integrity, e2e-types, spec-structure, openspec, scala-quality, test-temp-dir-hygiene, e2e-evidence-paths, e2e-user-cleanup, no-credential-leak, eslint-ts-rules, tokens and schemas all exit 0.
- sbt (`-J-Xmx3g`, nice 19, lane DB), in two shards:
  - Shard 1: PipelineRunStreamHeartbeatSpec, PipelineRunRoutesSpec, SseReconnectGapProbeSpec, PipelineRunRegistrySpec and PipelineRunCrossInstanceSpec. 5 suites, 71 tests, 0 failed.
  - Shard 2: PipelineAclSpec, PipelineRunServiceTerminalOrderingSpec and InsightRenderRunSpec. 3 suites, 45 tests, 0 failed.
  - These are every backend spec that references the route, the registry or `run-events`.

Red and mutation evidence, re-verified independently in a throwaway detached worktree. It has been removed.
- **Item 3, red against main.** I restored main's `usePipelineRunEvents.ts`, `SpineRunStatus.tsx` and `usePipelineRunStream.ts`, adding only the new type fields so ts-jest compiles, and stubbed `abortOnUpstreamDrop` as a no-op. Results:
  - Reconnect suite: 12 failed / 3 passed, the same set as `red-usePipelineRunEvents-reconnect.txt`.
  - SpineRunStatus stale: 5 failed. reduxTerminal: 3 failed. abortOnUpstreamDrop: 1 failed.
  - The committed red `.txt` files are genuine.
  - The 3 deactivate/unmount/no-runId cases pass on main only because main never retries. They do go red under a "no clearTimeout" mutation (2 failed).
- Backend:
  - Removing both `keepAlive` and `prepend`: both route tests fail ("closed early ... failed=true").
  - Removing only `keepAlive`: the idle test fails.
  - Removing only `prepend`: the opening-frame test fails.
- Real-Vite probe (`frontend/scripts/dev-proxy-drop-probe.mjs`): HEAD gives OBSERVED (client aborted) in ~520 ms for both `destroy` and `end-socket`. With main's `vite.config.ts` both modes HANG for 6 s (exit 1). This matches the committed `proxy-drop-probe-*.txt`.
- Every mutation D6 lists goes red:
  - no-dedup: 1 fail
  - reconcile-first (reconcile before the fetch): 3 fail
  - retry-on-404: 1 fail
  - no-reconnect: per evidence
  - skip-reconcile: per evidence
- Additional mutations of my own:
  - no reset on activation: 1 fail
  - adopt-first-runId: 1 fail
  - drop `null` from the D7 clear: 1 fail
  - fanout `else scheduleRetry` removed: GUARD plus one pre-existing test fail
- **A surviving mutation.** Removing `attempt = 0` (`usePipelineRunEvents.ts:226`), the backoff reset on a validated stream that D4 requires, leaves all 30 tests green. See CR4.

Rulings on the items the executor flagged:
1. **Opening SSE comment frame (beyond D2): accepted.** The executor's evidence holds up:
   - `idle-scenario.txt` shows the proxy path gets no headers at all until 60.2 s, while the direct path has headers at 0.1 s.
   - On the live lane stack, a proxied `fetch` of run-events got headers and the `:\n\n` frame in 59 ms.
   - Without it, the hook's "validated → clear stale" step waits up to 15 s through the dev proxy.
   - It costs 3 bytes, and the spec delta and a red-first test cover it. One part of the e2e comment is not accurate (see Non-blocking).
2. **Two edited existing tests: accepted as the D7 consequence, not a fixture edit hiding a defect.**
   - D7 clears `sseActive` when the POST settles terminal. A settling POST therefore no longer models "a run whose SSE stream never terminates" (PipelineDetailPage.test), or "terminal arrives only on the stream" (analyze T4).
   - Keeping the POST pending preserves each test's original premise.
   - I verified D7's safety claim: `usePipelineRunAndSaveActions.ts:78-80/93-95` refreshes run history and every Output preview when the POST settles.
   - The surrounding comments in PipelineDetailPage.test.tsx (1527-1537, 1570-1572: "the run submission itself succeeds", "`submitPipelineRun` itself resolves normally") now contradict the never-settling mock. See CR3.
3. **Red runs committed as `.txt`: genuine.** I verified them against main's code as described above.
4. **`eslint-disable-next-line react-hooks/set-state-in-effect` (`usePipelineRunEvents.ts:110`): accepted.** A justification comment sits right above it, and the repo has 6 other precedents (`usePipelineDraft.ts:108`, `useOutputSavedStatus.ts:25`, and others). Resetting on an `active` edge is a legitimate synchronization reset.
5. **Session module-state allowlist entry: the entry itself is correct** (an immutable constant with no user data). But it grows a file that is already over the limit. See CR1.

Issues:
- **File length (CONTRIBUTING.md line 24 and Follow-ups rule 1: "a change that grows a source file already over the limit splits it in the same PR").** Three over-limit files grew:
  - `frontend/src/shared/session/sessionModuleStateAllowlist.ts` 449 → 453
  - `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.test.tsx` 486 → 487
  - `frontend/src/features/pipelines/hooks/usePipelineDetailPage.analyze.test.tsx` 407 → 409
  - tasks.md 6.2 is ticked "Files under ~400 lines", which is not true.
  - Every file this change creates is under 400 lines. The largest is `usePipelineRunEvents.reconnect.test.ts` at 321, and `usePipelineRunEvents.ts` is 265.
- Stale doc comment: `usePipelineRunEvents.ts:24-28` still says `runId` is "Not read by this hook (a single explicit run-watch never reconnects ... no dedup bookkeeping)". The hook now reads it for reconcile and dedup.
- Untested D4 behaviour: the backoff `attempt` reset (surviving mutation above).

### Phase 3: UI Review — PASS (one functional gap, already raised as CR2 under Phase 1)

Lane stack started with `start-servers.sh` on 7075/9982 and lane DB `helio_hel1643`, then stopped with `stop-servers.sh`. I created one throwaway user and deleted it by exact id with `buildUserDeleteSql`; 0 rows remain.
- Happy path: Run pipeline → `Snapshot replaced: 2 rows` / `Run status: succeeded`.
- Mid-run drop: I patched `fetch` so the first run-events returned one `running` event and then ended, with later attempts failing, and held the run POST. The chip read `Running… (reconnecting)` / `Run status: running, live updates reconnecting`. After the POST was released it settled on `Snapshot replaced: 2 rows`. Reconnect attempts then stopped (4 before, 4 five seconds later), which is the D7 sseActive clear.
- Breakpoints with the stale state:
  - 1440 desktop spine (screenshot) and 1100: chip 166 px, no overflow (scrollWidth equals clientWidth), no horizontal page scroll.
  - 768 and 390 mobile header: the marker shows, with no overflow.
  - Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1643/evidence/.concertino/scratch/HEL-1643/eval/stale-1440.png` and `.../stale-768.png`.
- Console: the only error is a 404 on `GET /api/pipelines/:id/schedule` (a pipeline with no schedule). That is pre-existing and unrelated to this diff.
- Accessible name: the aria-label carries the reconnecting text, and the chip is a non-interactive status span.
- Playwright:
  - `e2e/hel1643-run-events-reconnect.spec.ts` passed 3 of 3 runs (workers=1).
  - Related specs passed 48 of 48 (workers=2): hel1631-draft-mode, hel912-lanes-rejoin, hel1579-pipeline-spine-layout, hel908-full-flow, hel1582-mobile-pipeline-fit-and-touch and auth-cookie-migration.
- D6 intermediate assertion: correct. Before the POST is released, it asserts the full-text `toHaveText("Running…")` and the plain `aria-label` `Run status: running`. With redux still `queued`, only a validated reconnect clears `stale`.

### Overall: FAIL

### Change Requests
1. **File length: undo the growth of the three over-limit files (fix in this PR).**
   - `frontend/src/shared/session/sessionModuleStateAllowlist.ts` (+4 lines): drop the module-level `PERMANENT_STATUSES` Set from `usePipelineRunEvents.ts:59`, so no allowlist entry is needed. For example, use a local `const permanent = status === 401 || status === 403 || status === 404` in `connect()`, or put the Set inside the hook. Then remove the entry.
   - `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.test.tsx` (+1) and `frontend/src/features/pipelines/hooks/usePipelineDetailPage.analyze.test.tsx` (+2): either bring each file's net growth to ≤ 0, or split each file below ~400 lines as CONTRIBUTING.md line 24 requires.
   - Then make tasks.md 6.2 true.
2. **Spec divergence: show the reconnecting marker whenever the stream is stale and the displayed status is `queued`/`running`.**
   - At `frontend/src/features/pipelines/ui/spine/SpineRunStatus.tsx:37-38`, change `run.sseStale && sseInFlight && (displayStatus === "queued" || displayStatus === "running")` to `run.sseStale && (displayStatus === "queued" || displayStatus === "running")`.
   - Add a case to `SpineRunStatus.stale.test.tsx`: `sseStatus: null, sseStale: true, runStatus: "queued"` → `Queued… (reconnecting)` plus the reconnecting accessible name. It must be red before the fix; today the mutation survives.
   - Alternatively, if this case is deliberately excluded, change the spec delta and design D5 to say so. Code and spec must agree.
3. **Fix the comments the code now contradicts.**
   - `frontend/src/features/pipelines/hooks/usePipelineRunEvents.ts:24-28`: rewrite the `runId` JSDoc. The hook now reads `runId` to pick the watched run, for the run-history reconcile and the `onTerminal` dedup.
   - `frontend/src/features/pipelines/ui/PipelineDetailPage.test.tsx:1527-1537` and `1570-1572`: these still say the run submission "succeeds" / "resolves normally". The mock now never settles (the D7 reason given at 1561-1563).
4. **Cover D4's backoff reset.** Add a case to `usePipelineRunEvents.reconnect.test.ts`: fail (1 s), fail (2 s), then a validated stream that later drops. The next reconnect must be scheduled at 1 s, not 4 s. Prove it red by deleting `attempt = 0` at `usePipelineRunEvents.ts:226` (today all 30 tests stay green under that mutation).

### Non-blocking Suggestions
- `e2e/hel1643-run-events-reconnect.spec.ts:12` says "`page.route` bypasses the Vite proxy". That is true only for the `fulfill`ed first stream; `route.continue()` goes through the dev server's proxy, which is why the opening frame matters there. Also, `realStreamOpened()` fires when the continue is issued, not when the response arrives. The full-text auto-waiting assertion makes this harmless, but `page.waitForResponse` would match D6's wording exactly.
- `pipelineRunFanout.cleanEnd.test.ts` (GUARD): the existing test "resets the attempt counter to 0 once a connection succeeds" already fails under the same `else scheduleRetry` mutation. The new guard is fine but partly redundant. design.md D6 asked to identify the existing covering test first.
- Correct design.md D5 (no modifier class shipped) and complete `files-modified.md` (allowlist file, real per-file descriptions).
- `PipelineRunStreamHeartbeatSpec`'s first test never unbinds its server binding (it relies on `system.terminate()` in `afterAll`). Unbinding would keep the spec tidy if more cases are added.
