# HEL-1971: RowCapRunSpec large-read permit test fails intermittently on CI (2 was not equal to 1)

## Description

origin_kind: followup
origin_ticket: HEL-1012

Main CI on 149e3d138 (HEL-1960, which touched only helio-mcp) failed in `backend (1)`. The failing test is `RowCapRunSpec` "the large-read permit should be held from before the first page request until the rows exist, one permit per read (R6/M11 order)": `2 was not equal to 1 (RowCapRunSpec.scala:162)`. That test came with HEL-1012 (PR matto00/helio#1346). The next main commit's backend shards passed. The failed job was rerun once.

Unverified hypothesis: the test before it holds the permit and releases it in a `finally` by completing a promise. That `RELEASED` (or `ACQUIRED`) can land in the shared `log` after this test's `log.clear()`. If so, this is a test race, not a permit defect. Confirm it with a probe before fixing.

## Acceptance criteria

* A root cause is confirmed by a probe: a test race, or a real double acquire of the permit.
* If it is a test race, the test no longer depends on the order of async events from another test. If it is a real defect, fix the permit and add a test that is red first.
* The test passes repeatedly under CI's test-group concurrency (`HEL924_TEST_GROUP_CONCURRENCY=2`).

## Agent notes

* CI run 47073482806, attempt 1, job 144138567986 (main, 149e3d138). Driver reports a second failure since filing: HEL-1907's PR #1355, `backend (0)`, rerun job 144611116264 (claim, verify).
* Spec: `backend/src/test/scala/com/helio/services/pipelines/RowCapRunSpec.scala`, the "the large-read permit" block (`recordingGate`, the `log` buffer).
* Premise check (orchestrator, Setup): line 162 is `events.count(_ == "RELEASED") shouldBe 1` — the CI failures saw TWO RELEASED, while line 161 (ACQUIRED == 1) passed.
