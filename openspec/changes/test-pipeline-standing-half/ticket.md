# HEL-2014: Test the pipeline half of the standing predicate in the dashboard list's pipeline-fed flag

## Description

Found while delivering HEL-2002. The evaluator and the final-gate skeptic both noted the same gap, and the owner
triaged it as standalone.

HEL-2002 made `hasPipelineFedPanels` on `GET /api/dashboards` count only Output panels whose Output is live. "Live"
uses HEL-1863's shared `OutputStanding.Predicate`. That predicate has two halves: the Output's creator needs edit
standing on the dashboard, and also on the Output's pipeline.

`DashboardPipelineFedFlagSpec` has tests where the dashboard half fails: a creator with no grant, and a creator left
with only a viewer grant. No test fails only the pipeline half. Today that half is covered only indirectly, through
the shared constant and HEL-1863's own tests. If the flag's statement stopped applying the pipeline half, no flag test
would go red.

## Acceptance criteria

- [ ] A `DashboardPipelineFedFlagSpec` case: the Output's creator holds an `editor` grant on the dashboard but neither
  owns the Output's pipeline nor holds an `editor` grant on it. `hasPipelineFedPanels` is `false`, and the panel list
  reports that panel `outputAccess: "removed"`.
- [ ] A mutation that drops the pipeline half of the predicate turns the new case red. Record the red run.

origin_kind: followup
origin_ticket: HEL-2002
