## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `4689ee3a948940a09a54456571a2b175ee2db425`. The base was resolved live with `resolve-review-base.sh` as `2283ab5028ca04e39bf1f2c5b8a7370a0d69c541`, which is also the merge-base. Scratch output is in `/home/matt/Development/helio/.concertino/scratch/HEL-1643/skeptic-final/`.

### What I verified (with evidence)

**AC1, reproduction across run, restart and idle.**
- `repro-evidence.md` and the `evidence/{run,restart,idle}-scenario.txt` files record each scenario on both paths: through the proxy (7075) and direct to the backend (9982).
- On the direct path, the idle stream got `ECONNRESET` at 60.2 s. That is a server-side cut by Pekko's default idle-timeout.
- Through the proxy, the same idle case returned a Vite-generated `502` with no backend log line. During a restart, the proxy returned five `502`s from ECONNREFUSED.
- I re-measured the fixed behaviour myself on the lane stack. I opened `curl -N` on both paths for 33 s with no run. Both paths got headers at once and then 3 frames (`:\n\n` x3: one on open, then at 15 s and 30 s). The proxied stream was no longer stuck before its headers.

**AC2, verdict and fix.**
- Verdict: server-side, plus two dev-proxy behaviours.
- Server fix: `PipelineRunStreamRoutes.scala`, `keepAlive(heartbeatInterval)` plus `prepend(Source.single(Frame))`.
- Proxy fix: `abortOnUpstreamDrop.ts`, wired into `vite.config.ts` for `/api` and `/health`. The proxy behaviour is documented in CONTRIBUTING.md and in a comment in `vite.config.ts`.
- Red-first evidence exists in `evidence/red-heartbeat-spec.txt` and `red-initial-frame.txt`.
- I ran `sbt -J-Xmx3g testOnly` on PipelineRunStreamHeartbeatSpec, PipelineRunRoutesSpec and PipelineAclSpec: 82 tests, 0 failed. Both heartbeat cases ran.
- I re-ran `node frontend/scripts/dev-proxy-drop-probe.mjs destroy` and `end-socket` against the fixed config. Both exit 0, "OBSERVED (client aborted) after 512 ms".
- Main's hang baseline is committed as `evidence/proxy-drop-probe-main-*.txt`.

**AC3, client reconnects and shows a stale (not frozen) state.**
- Traced in code:
  - `usePipelineRunEvents.ts` treats a clean end, a read error, a fetch error and a non-SSE response as a drop. It sets `stale`, then retries with `computeRetryDelayMs`.
  - 401/403/404 are permanent.
  - After a reconnect, it reconciles the run record only once the new stream is validated (subscribe first).
  - `terminalFiredForRun` deduplicates `onTerminal`.
  - `SpineRunStatus.tsx` renders the marker.
- jest: I ran 44 suites / 487 tests (the hook, stream, chip, fanout, proxy-hook and PipelineDetailPage families, 3 workers). All pass.
- The reconnect test's server fake is order-sensitive. It delivers a terminal only to streams already subscribed, so a reconcile-first implementation would fail it.
- e2e `hel1643-run-events-reconnect.spec.ts`, `--repeat-each=3`, 1 worker, lane DB: 3/3 passed.
- I also checked it live myself in the MCP browser. I patched `fetch` so run-events always sends one `running` event and then ends cleanly, and held the run XHR.
  - The chip read `Running… (reconnecting)` with aria-label `Run status: running, live updates reconnecting`.
  - After I released the POST it settled on `Snapshot replaced: 2 rows` / `Run status: succeeded`.
  - In the 36 s that followed there were no further run-history reads and no further console entries, so the reconnect loop stops once the POST settles (D5/D7).

**Opening SSE frame (beyond D2): accepted.**
- It is needed. http-proxy flushes headers only with the first body byte, so without the frame a proxied reconnect stays unvalidated for up to 15 s. During that time `stale` stays set and the subscribe-then-reconcile step cannot run.
- It is harmless:
  - Both clients ignore `:` lines (`runEventsSseReader.ts` and the fanout parser in `pipelineRunFanout.ts:312-314` both match only `event:`/`data:`/blank).
  - No other run-events consumer exists in `frontend/src` (grep).
  - The subscription is created before the response, so the ordering is unchanged.
- The spec delta (`specs/pipeline-run-sse/spec.md`) states it as a requirement with its own scenario. The red evidence fails on it alone.
- The idle-timeout mutation is still caught with the opening frame present, because the idle-timeout counts from the last byte and `finished.getCount` would still fail at about 2 s.

**D7 consequence (onTerminal skipped when the POST settles first): acceptable.**
- `handleRunPipeline` and `handleDryRun` (`usePipelineRunAndSaveActions.ts:73-102`) already call `refreshRunHistoryAfterRun()` and `refreshVisibleOutputPreviews(id)` when the POST resolves.
- The draft Save & run path does the same (`usePipelineDraftSettle.ts:96-104`).
- `resetRunScopedState` runs on `pending`.
- So the only `onTerminal`-exclusive case is a run started elsewhere, and no page POST is involved there.
- The trigger fires only on a transition to terminal. `usePipelineRunStream.reduxTerminal.test.ts` covers the new-run-with-leftover-terminal case.

**The two existing tests changed for D7: not weakened.**
- `PipelineDetailPage.test.tsx:1533-1578` and analyze `T4` now keep the run POST pending (`new Promise(() => undefined)`).
- Both tests are about an SSE-only path: "the stream never terminates" for the deferral bound, and "terminal arrives only on the stream" for `onTerminal` previews.
- A settled POST now legitimately closes the stream, so a pending POST is the only way to keep exercising the path each test names. Their assertions are unchanged.

**draftMode regex (`PipelineDetailPage.draftMode.test.tsx:451`): acceptable.**
- `/^Run status: queued/` is anchored, so it still rejects any other status.
- The redux `runStatus === "queued"` assertion on the line before is exact.
- The suffix appears only because jsdom's `fetch` is not mocked there.

**File length (~400-line rule).**
- `git diff --numstat` shows no file already over 400 lines grew:
  - `PipelineDetailPage.test.tsx`: +12/-13
  - `PipelineMobileLayout.test.tsx`: +4/-5
  - `pipelineService.ts`: +1/-1
  - `analyze.test.tsx` and `draftMode.test.tsx`: no net change
- Every created file is under 400 lines. The largest is `usePipelineRunEvents.reconnect.test.ts` at 341.
- Every grown file stays under 400: `usePipelineRunEvents.ts` 261, `PipelineSpineLayout.tsx` 376, `usePipelineRunStream.ts` 115.

**Gates (my runs).**
- `npm run lint`, `npm run typecheck` and `npm run format:check` all exit 0.

**UI / design (DESIGN.md).**
- The change is text and an accessible name on the existing `spine-header__run-status` chip. It adds no new class, token or one-off component.
- Screenshots, desktop dark and light and phone light at 390x844, all show `Running… (reconnecting)`:
  - `/home/matt/Development/helio/.concertino/runs/HEL-1643/evidence/.concertino/scratch/HEL-1643/skeptic-final/stale-dark.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-1643/evidence/.concertino/scratch/HEL-1643/skeptic-final/stale-light-2.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-1643/evidence/.concertino/scratch/HEL-1643/skeptic-final/stale-light-phone.png`
- The chip uses the same muted token colour and mono type as the plain `Running…`. Nothing overflows or clips in the header in either theme, and the phone header wraps it cleanly above "Add schedule".
- I switched themes by setting `data-theme` directly; the computed colour came from the token. This is a judgment from the images, not an mtime-ordering claim.

**Cleanup.**
- I created one throwaway user and deleted it by exact id with `buildUserDeleteSql` piped to `psql -d helio_hel1643`. 0 rows remain.
- I stopped the servers with `stop-servers.sh`; ports 7075 and 9982 are free.

### Verdict: CONFIRM

### Non-blocking notes
- A permanent refusal (401/403/404) also renders `Queued…/Running… (reconnecting)` while the POST is in flight, although no reconnect will happen. It is transient, because the settled POST takes over, but "live updates unavailable" would be more accurate wording.
- `PipelineRunStreamHeartbeatSpec.scala:84-131`: the bodies inside `withServer` are not re-indented (the evaluator noted this too).
- `evidence/mutation-heartbeat-interval-gt-idle-timeout.txt` predates the opening frame (`chunks=List()`). The mutation still holds as argued above, but the committed output is from an earlier code state.
- `evaluation-2.md` is untracked in the worktree; the orchestrator should commit it with the delivery.
