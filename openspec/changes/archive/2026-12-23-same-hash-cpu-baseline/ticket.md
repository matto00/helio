# HEL-2248: DraftSaveSameHashSpec's 600 ms CPU budget fails on CI runners

## Description

HEL-2221 added `DraftSaveSameHashSpec` "should refuse 16,000 same-hash client ids in a fraction of the CPU a hashed map
of them costs". It asserts the best of three runs is at most `RequestCpu.BudgetMs` (600 ms).

On PR #1567 (HEL-2227, which does not touch draft save) backend (0) failed on this test on the first attempt and again
on its rerun: the three runs took 1350, 890 and 710 ms, so the best was 710 ms against 600 ms (line 65). HEL-2221's own
lane reported its worst local single run at 620 ms. The test passed on main at 44937da21, so it is load-dependent and
will fail at random on other PRs.

Options: measure against a same-run baseline (the hashed-map cost) instead of a fixed wall of 600 ms, use a ratio, or
raise the budget with measured CI headroom. Check the other `RequestCpu.BudgetMs` users from HEL-2221 for the same
weakness.

origin_kind: followup
origin_ticket: HEL-2221

## Acceptance Criteria

- The 16,000-name CPU probe in `DraftSaveSameHashSpec` still fails on the pre-HEL-2221 behaviour (the quadratic hashed
  map, shown red by a recorded mutation) and passes reliably on CI.
- Every other `RequestCpu.BudgetMs` user (DraftPreviewSameHashSpec, ProposalSameHashRoutesSpec, StepSameHashRoutesSpec,
  SourceSameHashRequestRoutesSpec) is checked for the same weakness and changed the same way, each changed assertion
  shown red by a recorded mutation before and after.
- No production code limit changes (MaxSameHashNames, the refusals). No migration.

## Driver constraints (from the lane brief)

- Test-reliability ticket only; production code is touched only by temporary, reverted mutations.
- Choice of direction (same-run baseline, ratio, work count, or a raised number with measured CI headroom) is made with
  evidence and stated.
- Related, out of scope: HEL-2249 (DataSourceRoutesRowsAppendSpec fails when the whole sources route package runs). If
  the two share a cause (shared state in RequestCpu or SameHashNames), tell the driver before widening.
