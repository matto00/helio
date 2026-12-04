## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD db252ac8c56e4d7fc8f6fb8760d78e20feeb4b36 (branch task/split-backend-test-files-wave-4c/hel-1974;
change dir untracked). Artifacts read: ticket.md, proposal.md, design.md, tasks.md, skeptic-design-1.md, and lane
constraints. Precedent: `openspec/changes/archive/2026-12-03-split-infrastructure-test-files/` (design.md and
evidence/ci-weights-refresh.txt).

### What I verified (with evidence)

- **File list and counts (re-measured).** `wc -l` on the fourteen files gives exactly the ticket's counts
  (408 ... 2737). `RowCapRunSpec.scala` has 202 lines.
- **Round-1 CR1 (D2 vs D3 helper-only extraction): addressed.** D2 now has an explicit "Class-count rule" that
  governs over 4b's "helpers used by one class stay in it". The rule is: move the preamble to support files first,
  and split the tests into behaviour-group classes only if they still exceed the limit. D2 also explains how this
  meets the ticket's "split by behaviour group" AC. D3's class-count bullet now defers to D2, so the contradiction
  is gone. I re-measured the per-file intended counts against the preamble line (the first `should`/`when` block):
  GuardIntegration 219, AlertRule 124, Auth 125, Schedule 113, FireTime 226, AlertEvaluation 135, AutoRun 142,
  EditorPersistence 223, Telemetry 229, TerminalOrdering 421 (design says 420; the difference is one line and
  immaterial), CreateTransactional 114, CycleDetection 129, DashboardAuthoring 281 and PipelineRunService 448. Each
  stated class count is feasible:
  - The one-class files have at most 290 test lines.
  - The two-class originals have 620, 686 and 651 test lines, so about 310-345 lines per class plus a header.
  - PipelineRunServiceSpec has about 2,250 test lines, so about seven classes of about 320 lines.
  The CI-time estimate (about nine extra DB starts) is now stated up front. Its per-start cost of 1.0-2.2 s
  matches 4b's own CI refresh (`ci-weights-refresh.txt`, "setup 1.0 s ... 2.2 s" rows; 2.8 s for the one
  pg_dump-loading class). D3 also says what to do if a leg goes over 560 s: merge classes back down first.
- **Round-1 CR2 (counts): addressed.** Source `in {` counts measured: AlertRule 19, Auth 32, Schedule 27,
  FireTime 10, AlertEvaluation 34, AutoRun 21, PipelineRunService 93. The `cleanDb()` occurrence counts include the
  `def` line and are consistent with round 1. The top-level blocks of PipelineRunServiceSpec are exactly 18
  (`:448 609 725 811 872 917 946 1017 1086 1255 1489 1570 1693 1933 1963 2213 2270 2605`). Design Context and D1
  now carry these numbers. The false sentence about every cleaning file is replaced by the specific non-cleaning
  test list (Schedule `:258`, AutoRun `:299`/`:401`, AlertEvaluation `:136-200`), which D3 repeats as the C4
  starting points.
- **Round-1 CR3 (flake title): addressed.** `AuthoringTelemetrySpec.scala:499` reads
  `"accepts 'rejected' and emits a correlated telemetry line" in {`. D1 quotes it byte-exactly with the full
  name, and notes that the brief and ticket.md omit the quotes and that the source is authoritative. ticket.md is
  not edited, which is correct.
- **Round-1 non-blocking notes:** all three are carried into the design.
  - Splitting PipelineRunServiceSpec's and TerminalOrdering's >400-line preambles over two or more support files
    is in D2.
  - The fresh-DB delta semantics of `countAssertionRows()` are in D3.
  - D6's first pass now uses runtime (JUnit) test counts.
- **No new errors from the revision (whole-design check).**
  - D3's per-test order rule plus D2's fewest-classes rule lower the order-dependence risk: ten originals stay as
    one test class, so no test moves to a fresh DB.
  - tasks.md is consistent with D1-D7.
  - Standing constraints C1-C7 match D3/D5/D6.
  - The weights, references and guard steps are unchanged from round 1, which verified them.
- **Epic-id hygiene.** The only `HEL-` ids in the change dir are 1926, 1936, 1948, 1972, 1973 and 1974.

### Verdict: CONFIRM

### Non-blocking notes

- D1's examples of "a block over ~350 lines" (`:1255-1488` 234, `:1693-1932` 240, `:1963-2212` 250, `:2270-2604`
  335) are all under 350 by measurement. No top-level block in PipelineRunServiceSpec is over 350. Read literally,
  that clause never fires. Treat the cited ranges as the large blocks to consider when packing classes, not as
  mandatory intra-block splits. D2's fewest-classes rule governs, so do not split those blocks just because D1
  cites them.
- If D3's order rule forces dependent PipelineRunServiceSpec tests (shared `dummyUser`) to stay together beyond
  what fits in 400 lines, that is a conflict between two ACs. Raise it as an escalation rather than resolving it
  silently. The design covers this only implicitly, through its "stays together" and follow-up-triage clauses.
