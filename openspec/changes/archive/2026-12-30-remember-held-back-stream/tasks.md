## 1. The refresh button (first commit, alone)

- [x] 1.1 Red: component test in `DashboardRefreshLine.refreshButton.test.tsx`: focus the button, let the text arrive, same element, still focused, Enter/click refreshes once; owner and viewer form; save the raw red output in `red-run/`
- [x] 1.2 `key="refresh"` in all three forms; the test is green; commit with hooks on
- [x] 1.3 Probe (not committed): hel1681 keyboard and hel1738 `:162`, repeated locally with the text delayed, red before and green after; a tap that straddles the swap is lost before, works after; results in `measurements.md`

## 2. Backend

- [x] 2.1 Red: `LatestRunFinishedRunsSpec` (real database; new file, `PipelineRunRoutesSpec` would pass 400 lines): `finishedRuns` with a failed, a dry, a running and an overlapping later run; `[]` when nothing finished; viewer grantee gets it; no-access and unknown callers get today's identical 404
- [x] 2.2 `finishedRuns` on `LatestRunResponse` from `latestFinishedInternalBatch` (D5); the spec is green
- [x] 2.3 `schemas/pipelines/latest-run-response.schema.json`, drift check wiring as its siblings, api-contract skill entry, `pipelines/README.md` if it lists the route; the spec validates a real answer against the schema
- [x] 2.4 Seam fixture `shared-test-fixtures/run-sharing/latest-run.json`, checked in `SharedRunSeamSpec`

## 3. Frontend

- [x] 3.1 Red: jest for D6 and D7 (failed, dry, in progress, overlapping, every 60 s busy for 50; rows stored late told once more and only once; old server without the field); the stream mock answers `finishedRuns`; raw red output saved
- [x] 3.2 `reconcile` through `applySnapshot` with the 30 s margin, and the repeat; 3.1 green
- [x] 3.3 Red: jest for D2 to D4 (list in 5.1); raw red output saved
- [x] 3.4 The memory, the waits and the `online` listener (`streamHeldMemory.ts`, wired in `runEventStream.ts`); its state is inside the fan-out's `stream`, which the session reset already covers; 3.3 green
- [x] 3.5 The seam test reads `latest-run.json` through `reconcile`

## 4. Docs

- [x] 4.1 File header comments in the changed services say what is true now; `CONTRIBUTING.md` only if it names the changed behaviour

## 5. Tests

- [x] 5.1 Jest cases exist for: second dashboard reads at once; count carried over a switch; not learned from one failure, three quick failures (restart), offline, a sleep (late timer), 401, 429 x 3, 5xx; learned from 504 after 12 s; cleared by a whole message, sign-out, another account; `online` tries at once, bounded; openings per 5 minutes with fast switching; nothing learned = same requests as before; leave and return within the settling wait keeps the fallback
- [x] 5.2 `hel2269` "twenty pipelines" seeds 4 at a time and runs 3 at a time (a user may have 3 runs under way; each group of at most 10 ends before the run window is cleared); times before and after in `measurements.md`
- [x] 5.3 The three tables of design.md in `measurements.md`, with the raw results in the evidence folder
- [x] 5.4 hel1681, hel1738, hel2269 and hel1643 pass in full, 2 workers
- [x] 5.5 Mutations: drop the key; drop the memory; use only the newest run; drop the repeat: each turns a named test red
- [x] 5.6 Gates: lint, format, typecheck, jest, build, one full backend suite
