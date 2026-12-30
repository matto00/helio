## Standing Constraints

- [C1] Test and test-support code only. A product fault is reported with proof and nothing in the product is changed.
- [C2] No longer timeout alone, no retry, no weaker check; each test names the fault it still catches and is shown red on it.
- [C3] Every plant and mutation in product code is reverted and never committed; raw red output is committed as `.txt`.
- [C4] A secret guard is shown red on a planted leak that comes at once and on one that comes after its capture ended.

## 1. Tests: make each fail on purpose, before any edit (evidence/red-*.txt)

- [x] 1.1 D1: late answer for `p/a.csv`; red on key order, and rows still in name order (probe output says which)
- [x] 1.2 D2: late check in SchemaHoldSpec; red with 0, and a probe that orders last-chunk-pulled against release
- [x] 1.3 D3: threads logging while the capture is read; red with ConcurrentModificationException
- [x] 1.4 D4: the deadline line of the test before arrives late; red with 2 lines
- [x] 1.5 D5: the default-settings warning arrives late; red with the marker
- [x] 1.6 D6: reset after the full answer; red with "Connection reset", and a probe that the whole answer had arrived
- [x] 1.7 D7: the fake's flag set late; red on `tlsCompleted`
- [x] 1.8 D8: the kill thread records its abort late; red on the abort count
- [x] 1.9 D9: R2 with a large live heap; red ratio, with the ordinary control's figures beside it
- [x] 1.10 D10: the chosen port held on 127.0.0.1; red with BindException
- [x] 1.11 D11: step 1's saved preview answered during the draft; red with the one GET, and page times of answer and click
- [x] 1.12 Report any further product fault to the orchestrator before going on; the other tests continue
      (D6: reported in the executor's return, proof in evidence/d6-probe.txt)

## 2. Tests: fix each cause

- [x] 2.1 D3 `RootLogCapture` with its open form; run every spec that uses it once
- [x] 2.2 D4 and D5 own ids and markers; the spec-wide last test in the three secret specs
- [x] 2.3 D7 `FakePgTlsServer.settle`; run every spec that uses it once
- [x] 2.4 D1, D2, D8, D9 in their specs; D10 helper, used by SqlHostSeamSpec and SqlConnectorRebindingSpec
- 2.7 (no task any more) D6: NOT done, and not to be done here. The spec is as on main: under load the server closes with no answer at all,
      product behaviour parked for the owner (design D6; evidence/d6-probe.txt, d6-continue-probe.txt)
- [x] 2.8 D9 meter: RequestCpu leaves the collector's and compiler's threads out; every spec that uses it run once
- 2.9 (no task any more) D8, the two other tests of SqlRowReaderSpec: NOT changed, their order check fails on a product fault
      (evidence/b-rowreader-order.txt)
- [x] 2.5 D11: the wait for step 1's saved rows, in the Discard tests only (owner: "Steady test, no ticket")
- [x] 2.6 Each plant of group 1 green on the fixed test (evidence/green-*.txt)

## 3. Tests: proof

- [x] 3.1 Each test red on the product fault it guards (evidence/mutation-*.txt), product tree clean afterwards
- [x] 3.2 D3, D4, D5: red on a leak at once and on one 1 s after the call; D4 from the logging test's own call (evidence/leak-*.txt)
- [x] 3.3 D9: 20 paired runs alone and 20 with the heap; the design's pass condition met (evidence/r2-noise.md)
- [x] 3.4 Repeats under load as in design.md; counts, failures and durations per test in evidence/repeats.md
      (run and recorded; all pass except D6, which is not fixed here: 3 of 20 runs failed with the change since removed)
- [x] 3.5 `git diff --stat` against the base shows no file outside tests, e2e and this change; gates pass
      (one full backend suite on 387733ce5: 16,987 passed, 2 failed, both in AuthorizationCodeTokensSpec, not from this change: evaluation-2.md)
