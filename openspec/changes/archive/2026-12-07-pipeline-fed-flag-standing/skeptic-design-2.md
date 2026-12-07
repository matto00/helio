## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD b4a3078c8666154c50134919db716203d273638a (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Round-1 CR1 (live-for-named-grantee case + user-context mutation) is addressed.** design.md D5 now has case (e)
  (userA's own Output on userA's pipeline, dashboard shared to userB as a named viewer, listed via the shared list →
  `true`) and says the system-to-user-context mutation MUST go red on (e); tasks.md carries it as standing constraint
  C15 and in 3.1/3.3; the spec delta adds "A named grantee lists a dashboard whose Output is live" → `true`. I confirmed
  the mutation would bite: DashboardSharedListRoutesSpec.scala:164-174 asserts a dashboard-only viewer/editor sees 0
  `outputs` rows on the NOBYPASSRLS `helio_app_test` pool, so a user-context JOIN to `outputs` drops every row for (e).
- **Round-1 CR2 (second caller) is addressed.** grep `pipelineFedDashboardIds` in backend/src: service call at
  DashboardService.scala:91, definition DashboardRepository.scala:77, and the direct test call at
  DashboardSharedListRoutesSpec.scala:159-163. D1 now names that test, keeps `Set(dash)`, and rewrites its comment;
  task 1.2 migrates it. The test has `ctx` (DbContext) in scope, so constructing an `OutputRepository` or calling via
  the system-context path is feasible.
- **Context claims re-verified against code.**
  - `OutputStanding.Predicate` is a public plain-text predicate over aliases `o`/`pl`/`d`; `OutputStandingOps` is a
    `private[pipelines]` trait self-typed to `OutputRepository`; `liveOutputIds` runs in `withSystemContext` and binds
    a string vector with `ANY($ids)` (OutputStandingOps.scala:18-53). Its methods are already called from outside the
    package (PublicPanelListResolver:96, DashboardPanelStatusService:57, AskAccess:50), so a new method there is
    reachable from DashboardService.
  - The old flag query is a Slick query on `panels` only under `withUserContext` (DashboardRepository.scala:73-89).
  - `DashboardService` already takes `outputRepo: OutputRepository` (DashboardService.scala:10,45,48); no new wiring.
  - Precedent: `DashboardChangesRepository.dataQuery` (lines ~40-50) already runs the exact shape proposed in D1
    (`panels JOIN outputs JOIN pipelines JOIN dashboards ... p.dashboard_id = ANY($ids) AND p.kind = 'output' AND
    #${OutputStanding.Predicate}`) in system context with a text-array bind; its comment states the same safety
    argument D2 makes.
- **Spec delta.** MODIFIED header matches openspec/specs/mobile-dashboard-meta-line/spec.md:64 verbatim; all three
  existing scenarios are carried over unchanged; new scenarios match D5 (a)/(b), (c), (e). The "SHALL NOT add a
  statement" clause is stricter than AC3's "or a measured, bounded addition" and D3's expected 2 → 1 satisfies it.
- **AC trace.** AC1 → D1/D2, tasks 1.1-1.2; AC2 → D5 (a)/(b), task 3.1; AC3 → D3, tasks 2.1-2.2. No AC uncovered, no
  scope drift (HEL-2003 explicitly excluded, no client change). D4 schema-description update needed:
  schemas/dashboards/dashboard.schema.json:35 still states the old rule.
- **File length.** DashboardPipelineFedFlagSpec 85 lines, OutputStandingOps 53; five new cases plus a parity check
  keep both well under 400; D5 says split if not.
- No TODO/TBD placeholders; acceptance signals are concrete (named red cases, named mutations, statement counts).

### Verdict: CONFIRM

### Non-blocking notes

- D3: if a Slick statement-logger ListAppender is used, BEGIN/COMMIT from `withUserContext`'s transaction may not be
  logged; state what the counter does and does not see so "2 → 1" is not over-read.
- The migrated DashboardSharedListRoutesSpec block (2) no longer tests an RLS fact (it runs in system context); its
  log label "role=helio_app_test" should be updated with the comment, or the block moved to a plain assertion.
- `p.output_id IS NOT NULL` remains redundant with the inner join to `outputs`; harmless.
