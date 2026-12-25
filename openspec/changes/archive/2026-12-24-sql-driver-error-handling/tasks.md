## 1. Red first

- [x] 1.1 Test seams and fakes for design P1 and P2 (extend a test fake only by adding modes)
- [x] 1.2 Red specs on unchanged production code, whole runner output kept, committed before section 2

## 2. Fix

- [x] 2.1 `SqlDriverCall` and `SqlDriverErrorException` (D1)
- [x] 2.2 Its use at every boundary and cleanup step, `poisonsConnection` included (D2, D6)
- [x] 2.3 The per-connect socket holder (D3); the cancel path needs no code, with guards (D4)
- [x] 2.4 Login methods (D5)

## 3. Proof

- [x] 3.1 P1 and P2 green; P3 guards; P4 mutations, one saved run each
- [x] 3.2 P5 specs green with no edits; full backend suite in shards
- [x] 3.3 P6 in the running lane backend after the change
- [x] 3.4 Connector README updated; no file created or grown past 400 lines

## Standing Constraints

- [C1] Documents and comments say what the code does: "driver errors become an ordinary connection failure".
- [C2] Every fake server binds port 0 on loopback; every probe takes its port as an argument with no default.
- [C3] The egress policy, address pinning and `loginTimeout=0` stay as they are; any loosening stops the run.
- [C4] No login method that works today stops working.
- [C5] The first push waits for the release schedule.
