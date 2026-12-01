# HEL-1918: Flaky backend test: InsightRenderServiceSpec "ER1, overlapping" failed main CI twice in a row

## Description

`InsightRenderServiceSpec` "should catch up a run whose write phase began before an earlier render started and committed
after it read (ER1, overlapping)" has long been on the lanes' known-flake list. It failed main CI on two consecutive
merges:

* 790fe00d6 (HEL-1898), run 46598503208, job 142473513289;
* 810894222 (HEL-1897, which touched `InsightRenderService`), run 46611088988, job 142516213899.

Both passed on a single rerun. The log around the second failure shows `render failed: TimeoutException: render
exceeded 600 millisecond`, so a 600 ms render timeout on a busy CI runner looks likely, but that is not yet confirmed.

## Acceptance criteria

* Root cause confirmed by a probe, for example a reproduction under CPU throttling.
* The test is deterministic without weakening what it proves.
* Remove it from the lanes' known-flake list.

## Driver brief additions (2026-12-01)

* Prove determinism with many repeated runs (state the count) under CPU pressure, plus mutations showing the test still
  catches the ER1 catch-up defect.
* If the probe reveals a real production race (not test timing), escalate: that is scope.
* The known-flake list is held in the driver's lane brief (not in this repo); removal is reported to the driver.

## Agent notes

* Logs: the failing attempt is attempt 1: `gh run view <run> --attempt 1 --log-failed` (`--job <id> --log-failed` shows the
  passing rerun).
* Premise validation: `.concertino/runs/HEL-1918/evidence/premise-validation.md` (main checkout).
