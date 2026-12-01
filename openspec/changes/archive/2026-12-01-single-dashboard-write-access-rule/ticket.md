# HEL-1914: One implementation of the dashboard write-access rule: move HEL-1889's six re-check sites onto the V150 function

## Description

origin_kind: followup
origin_ticket: HEL-1898

HEL-1889 and HEL-1898 both re-check an editor's dashboard grant inside the write transaction, but they do it two ways:

* HEL-1898 added V150 `helio_dashboard_write_access`, a SECURITY DEFINER function, because its writes run in another
  user's database context.
* HEL-1889's six sites (panel and dashboard-contents writes) use their own query.

A parity spec keeps the two in step for now. Move HEL-1889's six sites onto the V150 function, so the access rule has a
single implementation.

## Acceptance criteria

* All re-check sites call the one function. The parity spec becomes unnecessary and is removed or turned into a direct
  test.
* No behaviour change: HEL-1889's and HEL-1898's race specs and `ExistenceNotLeakedRoutesSpec` pass unchanged, and the
  RLS specs pass as a non-superuser.

## Driver brief (2026-12-01, binding for this run)

* Behaviour-preserving consolidation (v0.12). The race specs, `ExistenceNotLeakedRoutesSpec` and the RLS specs pass
  UNEDITED as a non-superuser: record before/after runs with counts and list the spec files.
* Red proof for a refactor: mutations inside the V150 function and at a moved call site that the unedited specs catch
  (recorded, never committed).
* CONTRIBUTING refactor discipline: structural only. Any behaviour difference found (a site whose refusal answer would
  change, or a site running on a pool/role where EXECUTE is not granted) becomes an escalation, not a silent fix.
* HEL-1898 lesson: a `LANGUAGE sql` body failed with 42501 for a non-superuser (V150 is plpgsql).
* No migration expected (if one is needed it is V151, raised at Planning).

## Agent notes

* HEL-1898 archive: `openspec/changes/archive/2026-11-30-dashboard-patch-form-grant-recheck/`; evidence
  `.concertino/runs/HEL-1898/evidence/`.
* HEL-1889 archive: `openspec/changes/archive/2026-11-30-dashboard-write-grant-recheck/`; evidence
  `.concertino/runs/HEL-1889/evidence/`.
