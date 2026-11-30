# HEL-1889: Re-check the editor's dashboard grant at write time for panel, dashboard and form-submit writes

## Description

HEL-1882 was split by the owner on 2026-11-25. That ticket covers the pipeline side (Output create and its backfill, Output PATCH, insight refresh). This ticket covers the dashboard side.

Each of these writes checks the editor's dashboard grant in an earlier, separate step and never inside the write. A grant revoked between the check and the write therefore does not stop the write:

* panel PATCH (up to 3 separate transactions), delete, duplicate, updateBatch and batch create, plus dashboard contents. These run on the RLS-bypassing connection.
* dashboard PATCH (and its `/update` alias) and auto-layout. These run `writeFields` as the dashboard owner.
* form submit. This runs as the form owner (HEL-1784), with HEL-1175's submitKey dedupe under the dataset lock.

Single panel create (`POST /api/panels`) already re-checks through RLS. Patch-set apply and undo inherit whatever each underlying write does.

## Acceptance criteria

* Each listed write re-reads the dashboard grant inside its own transaction, after any lock it already takes. A refused write writes nothing and answers the route's existing refusal.
* A red-first race test for each path (the revoke lands between the admission check and the write), each failable by mutation.
* Non-race behaviour is unchanged, covered by GUARD tests.

## Agent notes

There is no existing dashboard-side predicate or race harness. HEL-1707's covers pipelines only. Design both, for three lock shapes: the bypass connection, writeFields as the owner, and the form owner's context. The full enumeration is in `.concertino/runs/HEL-1882/evidence/editor-write-enumeration-hel1882.md`. Run `ExistenceNotLeakedRoutesSpec` whenever a `ServiceError.Forbidden` producer is added (see HEL-1888).
