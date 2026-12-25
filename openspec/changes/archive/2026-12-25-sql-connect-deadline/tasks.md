## 1. Red first

- [x] 1.1 Fakes for the stalls of design P1 and P2 (extend a test fake only by adding modes; keep existing behaviour)
- [x] 1.2 Red specs for P1 and P2 on unchanged production code; save the whole runner output as `.txt` and commit it before section 2

## 2. Connection deadline

- [x] 2.1 Move the claimed read out of `SqlConnectorDriver.scala`, behaviour unchanged, own commit (D9)
- [x] 2.2 `ConnectSockets` EXPIRED and `expire()`, with a unit spec, races included (D2)
- [x] 2.3 `SqlConnectDeadline`, and `connect` under it with the failure order (D3, D8)
- [x] 2.4 Bounded lookup (D4) and the pooled borrow (D6)
- [x] 2.5 The two login subclasses, their two pools and the iteration cap (D5)
- [x] 2.6 `connectLimit` in `SqlReadCaps`, the engine entries, `testConnection` (D7)

## 3. Proof

- [x] 3.1 P1 and P2 green; P3 guards, each with a failing mutation
- [x] 3.2 P4 mutations, one saved run each
- [x] 3.3 P5 specs green with no edits but the one ruled assertion; full backend suite in shards (see evidence-index.md for the one failure and its rerun)
- [x] 3.4 P6 in the running lane backend
- [x] 3.5 Connector README updated; no file created or grown past 400 lines

## Standing Constraints

- [C1] The egress policy, address pinning and `loginTimeout=0` stay as they are; any loosening stops the run.
- [C2] Capacity is never released by a timer, only when the attempt has ended.
- [C3] No driver or socket read timeout is left on an open connection.
- [C4] No test waits 30 s or more. Every fake server binds port 0 on loopback; every probe takes its port as an argument with no default.
- [C5] Red and mutation output is saved by the runner itself, never retyped or condensed.
- [C6] No login method that works today stops working.
- [C7] The texts state that the deadline covers opening a connection, not steps on an open one.
- [C8] The branch is pushed after its texts have been checked.
