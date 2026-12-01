# HEL-1915: RLS test harnesses grant EXECUTE on functions consistently; fix HEL-1898's 200-vs-201 spec text

## Description

origin_kind: followup
origin_ticket: HEL-1898

Two small tidies found by HEL-1898:

1. **RLS test harnesses.** The shared RLS test harnesses do not all grant EXECUTE on database functions to the
   non-superuser test role. `DashboardLayoutRepairRlsSpec`'s harness was missing it, and HEL-1898 had to add it by hand.
   Grant EXECUTE consistently in one shared place, so the next SECURITY DEFINER function doesn't fail only in some specs.
2. **Spec text.** The archived HEL-1898 design.md (D-6) and the synced spec's delete-race scenario say a fresh unkeyed
   form append answers `200`. The route answers `201` (the PR body is right). Correct the synced spec under
   `openspec/specs/`.

## Acceptance criteria

* Every RLS harness gets EXECUTE grants from one shared helper; a spec that calls V150's function passes in each harness.
* The synced spec says `201`.

## Driver notes (claims, verified in premise-validation.md)

* A spec that calls V150's `helio_dashboard_write_access` passes in each harness as a non-superuser, non-bypass role;
  record the list of harnesses and runs.
* Red proof: a call to the V150 function in a harness that lacked the grant fails before (42501) and passes after
  (record; never commit a mutation).
* Verify the `201` claim against the route before editing the spec. The archived HEL-1898 design.md stays as is.
* No migration expected.
