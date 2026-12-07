## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 6cca881e433665e269c8888f3e4681d104ee77ff (change dir untracked, planning artifacts only).

### What I verified (with evidence)
- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/test-pipeline-standing-half/HEL-2014`.
- Premise, predicate shape: `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/OutputStandingOps.scala`
  `OutputStanding.Predicate` is `(dashboard half) AND (pipeline half)`. The pipeline half is
  `o.owner_id = pl.owner_id OR EXISTS(pipeline grant, grantee_id = o.owner_id, role = 'editor')`. Aliases `o`/`pl`/`d`,
  as design.md says.
- Premise, flag statement: `pipelineFedDashboardIds` joins `panels p`, `dashboards d`, `outputs o`, `pipelines pl` and splices
  `#${OutputStanding.Predicate}`. It is called from `DashboardService.scala:91`. The panel list's `outputAccess` goes through
  `liveOutputIds` (`PublicPanelListResolver.scala:96`). So M1 (shared predicate) hits both assertions and M2 (flag
  statement only) hits only the flag assertion, which matches the expectation in Decision 4.
- Premise, coverage gap: the current `DashboardPipelineFedFlagSpec.scala` is 153 lines (wc -l). Every "removed" case seeds the
  Output with `seedPipelineWithOutput(userB)`, so creator = pipeline owner and the pipeline half always passes. No existing
  case fails only the pipeline half. The ticket's gap is real.
- Fixture claim: `OutputHistoryFixtures.seedPipelineWithOutput` (lines 28-41) writes `outputs.owner_id = pipelines.owner_id = ownerId`,
  so it cannot express "creator does not own the pipeline". The spec-local insert in Decision 1 is needed.
- Feasibility of the spec-local insert: `outputs` (V94:206) has no unique constraint on name or owner and no trigger tying
  `owner_id` to the pipeline owner (grep of migrations for `ON outputs` found only indexes and RLS policies). Reusing the fixture's
  column list (`root_id = pid`, `node_step_id NULL`) also satisfies V98's `outputs_root_id_matches_node_step_id`. The spec
  overrides `seedDb = privilegedDb`, so RLS does not block the cross-owner insert. `reset()` truncates `pipelines CASCADE`,
  which cleans the extra row.
- Fixture users: `TwoUserRlsApiFixture` defines `userA`/`userB`/`userC` (lines 73-75).
- AC coverage: AC1 is covered by task 1.2 (flag `false` plus `Vector(Some("removed"))`). AC2 is covered by tasks 2.1 and 2.2 (M1 and M2,
  recorded red, restored). The viewer-grant case (1.3) follows the driver brief. The positive control (1.4) rules out a test that
  passes because the join dropped the row or the dashboard half failed, which is sound.
- No placeholders, no TODO/TBD. Proposal, design and tasks agree with each other. Test-only, with no API or schema delta needed. `skip_specs`
  is consistent with "Modified Capabilities: none". The statement-count spec stays unaffected, since no statement changes.

### Verdict: CONFIRM

### Non-blocking notes
- Decision 2 never says who lists the dashboards. The natural reading is owner A (`listFlags(userA)`, `panelOutputAccess(userA, dash)`),
  which matches the existing removed-case pattern. The executor should use A and say so in the test comment. Listing as B with
  `?include=shared` would also work, but it adds a variable.
- In M1, confirm that the existing removed cases stay green. They fail the dashboard half, so they should. If one turned red, the
  fixture would not be doing what the spec comment claims.
- The mutation evidence should include the exact mutated snippet, so that reading the `.txt` shows which half was dropped and
  from which statement.
