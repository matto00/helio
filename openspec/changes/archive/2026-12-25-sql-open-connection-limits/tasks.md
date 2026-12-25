### Tests, red first

- [x] 1.1 `SqlGateProxy` fixture (design, Proof plan)
- [x] 1.2 Red specs for P1 on unchanged production code; whole runner output saved as `red-run/red.txt`, committed first

### Backend

- [x] 2.1 `ConnectSockets`: sockets kept after success, `endOpen`, step limit, `opening` (D1, D7)
- [x] 2.2 `SqlOpenConnection`: map, `kill`, `step`, `cleanup`; `SqlStepLimitException` (D2)
- [x] 2.3 `SqlReadCaps.stepLimit`, registration in `connect` (D1)
- [x] 2.4 Steps in `SqlClaimedRead`, `readOn`, `SqlDriverCall.close`, `SqlRowReader` closes; reader uses `kill` (D3, D6)
- [x] 2.5 Pool: borrow and return reset, reuse rules, `resumed` removed (D3, D4)
- [x] 2.6 Connection test under one limit (D5); messages (D8)
- [x] 2.7 Cancel connection limit in both factories and the two login classes (D7)
- [x] 2.8 Connector README; no file created or grown past 400 lines

### Tests

- [x] 3.1 P1 green; P2 unit specs; P3 guards
- [x] 3.2 P4 mutations, one saved run each, listed in `evidence-index.md`
- [x] 3.3 P5: existing specs without edits; full backend suite in shards; total time of the new specs reported
- [x] 3.4 P6 on the running lane backend

## Standing Constraints

- [C1] The egress guard, address pinning and `loginTimeout=0` stay as they are; the egress guard specs are not edited.
- [C2] A long query that works today is never cut; no step contains the query or its fetches.
- [C3] No driver or socket read timeout is left on an open connection.
- [C4] Capacity is never released by a timer, only when the driver call has returned.
- [C5] No test waits 10 s or more. Every fake server binds port 0 on loopback; every probe takes its port as an argument.
- [C6] Red and mutation output is saved by the runner itself, never retyped or condensed.
- [C7] Public texts describe adding limits, in neutral words.
- [C8] The branch is pushed only after the driver session has checked its public texts.
