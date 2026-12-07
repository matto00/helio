# HEL-2002: hasPipelineFedPanels still counts access-removed panels (phone refreshed-line layout shift)

## Description

Found while delivering HEL-1863 (final-gate skeptic note, triaged standalone by the owner).

HEL-1863 marks a panel `outputAccess: "removed"` when its Output's creator lost edit standing on the dashboard or the
pipeline. The client's `feedingOutputIds` skips those panels, so `usePipelineFedFlagSync` records `false` once panels load.

The server's `hasPipelineFedPanels` on the dashboard list (HEL-1646) still counts a removed panel's Output. On a
dashboard whose Output panels are all removed, the phone skeleton reserves the refreshed-line slot and then collapses
it: a small layout shift. Only a boolean is exposed, so this is not a data leak.

## Acceptance criteria

- [ ] `hasPipelineFedPanels` counts only panels whose Output is live, using the same standing predicate as HEL-1863 (`OutputStandingOps`).
- [ ] A test covers a dashboard whose only Output panels are removed: the flag is `false`.
- [ ] No extra per-dashboard query beyond what the list already runs (or a measured, bounded addition).

origin_kind: followup
origin_ticket: HEL-1863
