## Standing Constraints

- [C1] Each full suite runs once per code version, through `.concertino/scratch/driver/gate-run.sh`; reviewers read its log and re-run one small check.
- [C2] New browser test time for this ticket is at most 45 s; the 6-pipeline test becomes the 20-pipeline one instead of getting a neighbour.
- [C3] No existing limit, setting or flag changes, and no migration beside V178 (owner, 2026-12-29); `GET /api/pipelines/:id/run-events` and public pages behave as before.
- [C4] If 1,200 joint reads a minute take clearly more than a quarter of one processor on this desktop (over 27 % in both of two warm runs), stop and report before going on.

## 1. Before

- [x] 1.1 Measure before (design.md "Measurements"): 1, 3, 10 pipelines at 5 s, table and metric/chart; 20 pipelines over HTTP/1.1; load at 120 single reads a minute
- [x] 1.2 Commit red tests: registry (terminal keeps a lasting subscriber, subscribe race), 20-pipeline browser test; raw output as `.txt`

## 2. Backend

- [x] 2.1 `PipelineRunRegistry`: `subscribeMany`, `remove`, lasting entries, terminal-only, 256 buffer that fails, race-free add and take-out (D2)
- [x] 2.2 `PipelineLookupOps.accessibleIds` and `PipelineRunReadOps` newest succeeded and newest finished run per pipeline, one batch (D3, D4)
- [x] 2.3 `AuthDirectives`: credential re-check as a function (session and PAT; no token in logs, no last-used write) (D4)
- [x] 2.4 Shared stream route: validation, access state machine, snapshot, heartbeat, reopen, end, 20 per account (D1, D3 to D5)
- [x] 2.5 Read budget (token bucket keyed by user id, clock injected), 2 requests and 3 reads at a time per account (D7)
- [x] 2.6 Joint read route: typed reads, dispatch through the real routes, NDJSON, 20 s per read, a closed connection stops and frees (D6)
- [x] 2.7 Mount both through one route group; `ApiRoutesTree.scala` must not pass 400 lines
- [x] 2.8 Measure the load at 1,200 joint reads a minute, both cases of design.md; apply C4
- [x] 2.9 V178 `node_snapshot_versions`: indexes, foreign key, RLS forced, grants for `helio_privileged`, `rlsTables`, dev-data teardown seed row; proven on a non-superuser migration run (D13)
- [x] 2.10 `NodeSnapshotVersions.raise` in the lowest write action, first after the guard; the remembered check in `distinctValueCountCapped`, keyed on the pair of version and first row's id (D13)
- [x] 2.11 Price of a joint request from the highest `row_index`, only for accessible pipelines, after taking the request place; the bucket lets a dearer request through when full and goes below zero; a failed weighing gives the place back (one test); API contract skill (the limit's text), `ReadBudget` comment (D13)

## 3. Frontend

- [x] 3.1 `runEventStream.ts`: one connection, settling, make-before-break, silence, backoff, 100 per stream (D8)
- [x] 3.2 Snapshot rules in `pipelineRunRecord.ts`, first-sight rule by age; fallback reads (D8)
- [x] 3.3 `pipelineRunFanout.ts` on top of it with the same public functions; joined announcements (D9); session-reset declarations
- [x] 3.4 `runReadBatch.ts` and the five read functions; history's delayed retry (D10); repeat on 429, one waiting batch, release on leave and sign-out, session-reset declaration (D11)
- [x] 3.5 "Updates delayed" in the meta row and the phone caption, both themes, `DESIGN.md` tokens; check it with the spoken card update (D11)
- [x] 3.6 Output metadata after a run: carried over only if valid just before, 60 s, then one joint re-read; at once when the rows' columns changed, and mounted cards take the new schema (D12)
- [x] 3.7 Opening an own dashboard joins metadata, summary and history (10 ms quiet, a lone read singly, rows never); a failed joint request falls back to single ones (D10)

## 4. Contracts

- [x] 4.1 `schemas/pipelines/`: both request bodies, stream events, joint read line; drift check stays green
- [x] 4.2 API contract skill, `docs/live-draft-preview.md` (Run-events SSE), `routes/pipelines/README.md`

## 5. Tests

- [x] 5.1 Backend, real database: `accessibleIds` agrees with `findByIdShared`; share removed, sign-out, expired session, revoked PAT, failed check, tier change; unknown and forbidden equal
- [x] 5.2 Backend: snapshot (missed run, newer queued run, success then failed, success then dry run, overlapping runs, none), cross-instance event, reopen and end, 21st stream, place given back, slow reader
- [x] 5.3 Backend: each read kind equals its single route byte for byte (200, 400, 404), mixed request, limits refuse without charging, session and token share a budget, a timed-out read keeps its place, one count of the 120
- [x] 5.4 Jest: every rule of the old fan-out tests kept on the new stream; first sight by age; success then failed or dry, also when the later run is already known from the fallback or by overlap; a snapshot naming a run that already waits at the gate is announced once; a read a person starts goes singly; three pipelines in one announcement keep all metadata; batch, 404 fallback, 401, partial answer
- [x] 5.5 Jest: cap reached: no error, rows kept, the words appear and go, new rows arrive; cap held 12 s with runs going on (requests counted); leave and sign-out while waiting; metadata read count; edit, run, remount reads afresh; a run that adds, drops or renames a column
- [x] 5.6 Seam test: the page's real request bodies are accepted by the real routes, and real frames are parsed by the page (shared fixtures)
- [x] 5.7 Browser: the 6-pipeline test becomes 20 pipelines, every card, HTTP/1.1; adapt the two held-stream tests and helpers that match `/run-events`
- [x] 5.8 Measure after, same method; `measurements.md` with both tables, reads a minute, median and slowest joint read, joint requests per announcement with 6x CPU throttling, and the load as a share of one processor
- [x] 5.9 Opening: tests for a dashboard the user can't open, one Output they lost, and every whole-request failure (429, 500, network, 404); measure 10 pipelines again: first minute, refusals, slowest change; reload within the minute; switch away and back
- [x] 5.10 Backend, real database: run and backfill raise the version with the rows and roll back with them; one row changed in place plus `raise` gives a fresh answer, without it the test shows the stale one; write on a second instance; write during the count; rows from before V178 are remembered; rows replaced without `raise` after an answer was remembered; the last Output of a node deleted and another added without a backfill; three reads at once count once; a refused request goes through no rows; prices at 9,999, 10,000 and 50,000 rows; foreign Output costs 1; 100 large reads pass a full bucket once
- [x] 5.11 Measure both load cases as built, warm backend, two runs each; compare with 25 %
- [x] 5.12 Merge main, one full backend suite on the result (on `e0ff54f62`: 16,954 passed, 1 failed, `WideRowRunSameHashSpec`'s CPU-time control under load; 3 of 3 passed when run alone)
