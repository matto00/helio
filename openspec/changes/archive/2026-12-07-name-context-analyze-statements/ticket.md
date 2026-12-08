# HEL-2017: Name the statements PipelineContextAnalyzeQueryCountSpec's statement cap expects

## Description

Found while delivering HEL-2003 (triaged standalone by the owner).

### Problem

`PipelineContextAnalyzeQueryCountSpec` caps the statements `GET /api/pipelines/context-analyze` runs with a bare
number: `(large._1 + large._2) should be <= 16` (line 82). As with the history route cap before HEL-2003, any extra
read can be absorbed by raising the number, and nothing says what each statement is.

HEL-2003 added the tools to fix this: a recording overload of `CountingDataSource` and `StatementLabel`. Together they
label every executed statement from its SQL text, per pool, and diff the observed statements against an expected
list, naming each unexpected or missing statement.

## Acceptance criteria

- [ ] The `<= 16` cap is replaced by a named list of the statements the route runs. Each label comes from the
  executed SQL via `StatementLabel`, with one comment per entry naming the code that issues it. The cap is the list's
  length.
- [ ] The 10 vs 200 pipelines equality assertion (`large shouldBe small`) is unchanged.
- [ ] A mutation that adds an unnamed statement to the route turns the spec red with a message naming the unexpected
  statement.
- [ ] A mutation that stops one expected statement from running turns the spec red, naming it as missing.
- [ ] The spec's other test ("omit a pipeline whose analysis fails...") and `DashboardListStatementCountSpec` are
  unchanged.

## Out of scope

`ProvenanceServiceSpec`'s caps (`readsA <= 7` at line 252, `userA <= 8` at line 258) are out of scope. They count
DB-context transactions through repository overrides rather than statements through the datasource proxy, which is a
different mechanism.

origin_kind: followup
origin_ticket: HEL-2003

## Driver notes (claims to verify)

- Owner ruling 2026-12-07: test-only Platform Readiness follow-up.
- Follow HEL-2003's pattern in `OutputHistoryQueryCountSpec` exactly: exact multiset match where the path is
  deterministic, sub-multiset only where a branch legitimately skips a statement, with the reason stated.
- If the observed statement set differs between 10 and 200 pipelines, that is a finding to report, not something to
  paper over.
- Both mutations recorded red with the naming message, then restored; never committed.
