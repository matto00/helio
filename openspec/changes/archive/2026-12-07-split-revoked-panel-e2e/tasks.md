## 1. Measure (red first)

- [x] 1.1 Lane setup: `createdb helio_hel2013`, `cd frontend && nice -n 19 npm ci`, start servers with
  `start-servers.sh` with DATABASE_URL exported in the same command; verify what `e2e/support/db.cjs` accepts.
- [x] 1.2 Read CI evidence (read-only `gh`): failing runs 47738079856, 47780815351, PR #1399 (x2), #1401, and a
  green main run; extract the test's duration and any per-step timing available (logs, traces). Record.
- [x] 1.3 Add a temporary per-step timeline to the existing test; run it unloaded and under HEL-1850 condition (i)
  (`--workers=2`, 2 pinned `nice -n 19` busy loops, exact PIDs recorded and killed). Record per-step times,
  repeated sequentially (at least 5 runs per condition).
- [x] 1.4 Attribute the time: seed vs. each audience vs. reloads/screenshots vs. the phone bisection. If a product
  route dominates, STOP and report.
- [x] 1.5 Commit the red evidence as `.txt` in the change dir before restructuring.

## 2. Restructure

- [x] 2.1 Split per audience over one serial `beforeAll` seed (design D2); close contexts in `afterAll`.
- [x] 2.2 Remove avoidable waits only where 1.4 shows a material share (design D3); keep every assertion and
  screenshot.
- [x] 2.3 Any timeout change (beforeAll or per test) justified in design/evidence by measured step times.
- [x] 2.4 Keep the spec under ~400 lines; lint/format/typecheck clean.

## 3. Verify

- [x] 3.1 Mutations (design D4): each split test goes red when its guarantee is broken; record and revert.
- [x] 3.2 Per-test times unloaded and under condition (i), at least 5 sequential runs each, on the final code;
  record in an evidence `.txt`.
- [x] 3.3 Confirm the coverage map AC1 (owner/viewer/share, themes) line by line, old vs. new.
- [ ] 3.4 PR CI: record each resulting test's duration on the e2e leg (done at Delivery).
