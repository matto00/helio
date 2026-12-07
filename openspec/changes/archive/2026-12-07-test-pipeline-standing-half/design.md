## Context

`OutputStanding.Predicate` (`backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/OutputStandingOps.scala`)
is `(dashboard half) AND (pipeline half)`, aliases `o`, `pl`, `d`. The pipeline half is
`o.owner_id = pl.owner_id OR EXISTS(pipeline grant to o.owner_id with role 'editor')`. It is spliced into
`liveOutputIds` (panel list `outputAccess`) and `pipelineFedDashboardIds` (the list flag), and into
`DashboardChangesRepository`.

The spec's fixture `OutputHistoryFixtures.seedPipelineWithOutput(ownerId)` always writes `outputs.owner_id` equal to
`pipelines.owner_id`, so it cannot express "creator does not own the pipeline".

## Goals / Non-Goals

**Goals:** a flag case red only when the pipeline half is not applied; parity with the panel list's `outputAccess`.

**Non-Goals:** production changes; the statement-count spec; other predicate callers.

## Decisions

1. **Fixture: a spec-local Output insert, not a fixture change.** Seed A's pipeline with `seedPipelineWithOutput(userA)`
   (pipeline, root, source, A's own Output), then insert a second `outputs` row on that pipeline with
   `owner_id = userB` via a private helper in the spec (same column list as the fixture insert). Changing the shared
   fixture's signature is avoided: it has many callers.
2. **Roles.** A owns the dashboard and the pipeline. B holds `editor` on the dashboard (dashboard half passes for B's
   Output), B's Output is bound to a panel. The dashboard has only that one output panel, so the flag is decided by
   B's Output alone.
3. **Three cases.** (a) no pipeline grant → `false` + `Vector(Some("removed"))`; (b) `viewer` pipeline grant → same;
   (c) `editor` pipeline grant → `true` + `Vector(None)`. Case (c) is the positive control: if (a) passed because the
   dashboard half failed or the join dropped the row, (c) would also be false and go red.
4. **Mutations (recorded red, then restored, not committed):** M1 drop the pipeline half from
   `OutputStanding.Predicate` (expect (a) and (b) red on both the flag and `outputAccess`); M2 replace the predicate in
   `pipelineFedDashboardIds` alone with a dashboard-half-only copy (expect (a) and (b) red on the flag assertion only).
   M2 is the ticket's literal hazard: "the flag's statement stopped applying the pipeline half". Also confirm M1/M2
   leave (c) green, and the full spec green after restore.
5. **Red-first evidence.** The new cases are green on today's code (the behaviour exists); the "red" for this test-only
   ticket is the mutation run. Mutation outputs are saved as `.txt` evidence and committed under the change dir, with
   the mutated diff recorded as text, never committed as code.

## Risks / Trade-offs

- `reset()` truncates `pipelines` CASCADE, so the extra Output row is cleaned with the rest.
- RLS: seeding runs on `privilegedDb` (`seedDb` override), so inserting an Output owned by B on A's pipeline is allowed.
- File length: spec grows from 153 to roughly 220 lines, well under ~400.

## Planner Notes

- Self-approved: spec-local helper instead of a fixture parameter (smaller blast radius).
- Self-approved: positive control case added beyond the AC to rule out green-for-the-wrong-reason.
