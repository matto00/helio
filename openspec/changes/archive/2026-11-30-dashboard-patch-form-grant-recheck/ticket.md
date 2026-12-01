# HEL-1898: Re-check the editor's dashboard grant at write time for dashboard PATCH, auto-layout and form submit

## Description

origin_kind: followup
origin_ticket: HEL-1889

The owner split HEL-1889 in two on 2026-11-30. HEL-1889 builds the dashboard grant predicate and the race harness, and covers the panel and dashboard-contents writes on the RLS-bypassing connection. This ticket covers the writes that run as another user, reusing that predicate and harness:

* dashboard PATCH, its `/update` alias, and auto-layout. These run `DashboardFieldWriteOps.writeFields` as the dashboard owner, with layout compare-and-swap retries.
* form submit (`DataSourceService.appendFormRow`). This runs as the form owner (HEL-1784), under the dataset lock, with HEL-1175's submitKey dedupe.

Each of these checks the editor's dashboard grant only in an earlier, separate step. A grant revoked between that check and the write does not stop the write.

## Acceptance criteria

* Each write re-reads the dashboard grant inside its own transaction, after any lock it already takes. A refused write writes nothing and answers the route's existing refusal.
* A red-first race test for each path (the revoke lands between the admission check and the write), each failable by mutation.
* Non-race behaviour is unchanged, covered by GUARD tests. Escalate any change before building it.

## Agent notes

* Start only after HEL-1889 merges (merged as e9969629a). Its premise validation is in `.concertino/runs/HEL-1889/evidence/premise-validation.md` in the main checkout.
* Lane note from HEL-1889 Planning: a submitKey resend after a revoke is already refused by the earlier admission check, so the in-transaction re-check should not change resend behaviour. Verify this.
* Run `ExistenceNotLeakedRoutesSpec` if the diff adds a `ServiceError.Forbidden` producer (HEL-1888).

## Driver constraints (owner rules carried from HEL-1882/1889)

* Any change to NON-race behaviour must be escalated with options before it is built. A race-only answer change is allowed but must be stated in the PR.
* Say in design.md where the re-check sits relative to each CAS retry and each user-context switch.
* AC detail: red-first race test per path (revoke AND downgrade-to-viewer between admission and write), each failable by mutation; lock-placement probes; GUARD tests pinning non-race answers; full spec files.
