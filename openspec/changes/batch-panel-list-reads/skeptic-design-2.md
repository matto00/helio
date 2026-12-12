## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD a599a03f36cdb33d48123d53dce8887e3db6c7c9 (planning artifacts uncommitted; no code change yet).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ... branch=task/batch-panel-list-reads/HEL-2081`.
- Read the lane constraints, ticket.md, proposal.md, design.md, tasks.md and workflow-state.md.
- Live resolver `backend/src/main/scala/com/helio/api/routes/dashboards/PublicPanelListResolver.scala` (188 lines)
  matches the design's Context. `resolveDataAsOf` (l.42-55) does per-panel `outputRepo.findByIdInternal` and
  `pipelineRepo.findByIdInternal`. `resolveOrphanedControlIds` (l.62-79) does a second `findByIdInternal` and then
  `isOrphaned` for each control. Removed panels short-circuit (l.120, l.136-138). `liveOutputKinds` is one statement
  (l.102) and `storedLayoutFor` is one dashboard read (l.173).
- The batch reads exist, use the same pool and decode the same way. `OutputRepository.findByIdsInternal(ids:
  Vector[String])` (l.146-148) uses `withSystemContext` plus `rowToDomain`, as `findByIdInternal` (l.140-141) does.
  `PipelineLookupOps.findByIdsInternal(ids: Vector[PipelineId]): Future[Map[String, Pipeline]]` (l.47-51) uses
  `withSystemContext` plus `rowToPipeline`, as `findByIdInternal` (l.40-43) does. Both return early on an empty id list
  and both use `inSet`. So D2 (identical domain objects, and a missing id behaves like `None`) and D3 (same privileged
  pool) hold.
- The count spec `PanelListStatementCountSpec.scala` pins `BasePrivStatements = 34` and `BaseAppStatements = 0`, and it
  has a `StatementLog` that records SQL text (l.48, l.86). D7 mutation 2's StatementLog route is therefore feasible.
- `PanelOutputStandingFixture` exists (testsupport, l.39-43). It extends `TwoUserRlsApiFixture`, the NOBYPASSRLS app
  pool fixture, so D6's harness is real.
- Round-1 change requests:
  1. Mutation 2 (unfiltered batch id set) now has a named killer. D7 adds an id-set assertion on a standing-removed
     panel, read from the StatementLog SQL text or from a recording repository subclass, and task 1.5 covers it. A
     standing-removed panel's Output row still exists (removal comes from the creator losing a grant, not a cascade
     delete), so the assertion can actually go red. Resolved.
  2. Mutation 3 now includes resolver-behaviour mutations: the wrong pipeline-map key, and `Set.empty` for orphans. D6
     now requires a non-null `dataAsOf`, a non-empty `orphanedControlIds` and an unbound Output panel to be visible in
     the bodies. Resolved.
- Round-1 non-blocking notes were adopted. D1 now states the exact id-set rule for when `pipelineRepoOpt` is `None`. D8
  runs EXPLAIN on the SQL the StatementLog captures, on padded tables (10k+ rows), with ANALYZE.
- AC coverage:
  - AC1 (a fixed count, lowered, still failable) is covered by D5, the second seed with 24 panels and the same number
    of dropdowns, and mutation 1.
  - AC2 (access unchanged, on an RLS-enforcing harness, removed and revoked panels included) is covered by D6's
    seven-caller matrix on the NOBYPASSRLS fixture. That matrix covers the brief's editor grantee and stranger, plus
    the removed and revoked-creator panels.
  - AC3 (byte-identical bodies) is covered by golden files committed before the change, with mutation 4 proving the
    comparator.
  - The brief's extras are covered: D3 and task 3.4 record the pool, D8 records the EXPLAIN, and the Planner Notes
    state the ~400-line split rule.
- I found no placeholders, contradictions or scope drift. The dropdown cardinality residual is neither an Output read
  nor a pipeline read. It is stated as a Non-goal and routed to follow-up triage, which fits the AC as written.

### Verdict: CONFIRM

### Non-blocking notes

- tasks.md lists 1.5 between 1.2 and 1.3. The order is sensible, but the numbering is confusing. Renumbering is optional.
- Two panels can be bound to the same Output. Deduplicate the ids before `findByIdsInternal`; the map lookups already
  handle this correctly.
- For the 24-panel seed, the dropdown placement must change from `i % 3 == 0` so the dropdown count stays at 4. D5
  says this; the executor should not reuse the existing modulus.
