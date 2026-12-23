## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed against the worktree at HEAD 44937da21425cb58ff242a69e5c07d8a536ac31f (= main; the change dir is untracked).
Paths below are under `backend/src/main/scala/com/helio/`.

### What I verified (with evidence)

**The orchestrator's premise corrections in ticket.md are right.**
- `services/pipelines/PipelineCreateWrites.scala:104` (`checkRootsReadOnly`) uses only `Some`/`None` from `findByIdOwned`.
  `:174` (`lookupOwnedRoots`) runs only when `indices` is `Some` (the transactional path, `:139-144`).
- `infrastructure/persistence/sources/DataSourceReadOps.scala:122-127`: `findByIdOwned` selects the whole row and maps it
  with `rowToDomain`.
- Simple path: `infrastructure/persistence/pipelines/PipelineWriteOps.scala:61` calls `findByIdOwned` again and uses the
  ids (`:83`). So both create paths parse each existing root twice. Confirmed.
- `services/pipelines/PipelineCreateTransaction.scala:62` passes `dataSources.map(_._2.inferredSchema)` to
  `outputNodeSchemas`. The schemas are used only to validate (`analyzeNodes`, `OutputFieldMappingCheck` via
  `nodeSchemaOf`, `:191-192`). Nothing persists them.
- 389.8 MiB is HEL-2215's pre-D8 run root-read figure (archived `design.md:39`, `:59-63`). It was never measured on create.
  The ticket now says this.

**D1 is sound.** `DataSourceRepository.withoutSchema`/`domainWithSchema` (`DataSourceRepository.scala:43-48`) exist and
project `sourceType` and `name`. Those cover the ownership checks and `PipelineWriteOps.create`'s use.

**D2(b)'s claim mechanism matches the spec.**
- `SchemaUnit.sqlRowsClaim` (`domain/connectors/SchemaUnit.scala:186`) is zero-wait once the unit is open, and
  `SqlRowsClaim.default` (waiting, shared pool) otherwise.
- That matches the canonical `source-read-limits` "REST schema inference charges..." requirement (spec.md:729-732). There,
  a request with no REST inference takes no *schema* claim and "its SQL reads SHALL claim as they do today", and any other
  rows-pool acquisition does not wait once the request holds capacity.
- A rows-pool claim that is not a schema-unit charge does not contradict "no schema claim". Rejecting `unit.schemaCharge()`
  is correct.

**D2(a)'s "held column list" is not what the design says it is.**
- `ResolvedSource.responseForClient` (`PipelineProposalService.scala:182-195`) is a `DataSourceResponse`. For a REST inline
  root it is built as `DataSourceResponse.fromDomain(updated)` (`services/sources/CreateSourceEnvelope.scala:99-101`).
- Its `inferredSchema` is a `Vector[InferredFieldResponse]` (`name`, `displayName`, `dataType`, and `nullable` defaulted
  through `legacyNullable`; `api/protocols/sources/DataSourceResponses.scala:175-215`). It is not the written
  `Vector[SchemaField]`.
- The written vector (`fields`, `CreateSourceEnvelope.scala:93`) is not exposed on `CreateSourceResponse`
  (`DataSourceRequestModels.scala:53-58`).
- On the plain `POST /api/pipelines` inline path, `resolveOneRootSourceId` (`PipelineRootWrites.scala:39-76`) discards the
  `CreateSourceResponse` and returns only a `DataSourceId`. `addRoot` shares that function.
- So "held" needs one of two things: a new plumbing path for the written vector, or a rebuild of `SchemaField`s from the
  response projection. The rebuild is a fresh allocation, and nothing charges it (HEL-2215 measured `toSchemaFields` at
  18.0 MiB on Sleeper). A strict "held equals stored" comparison also differs on `nullable` (`None` stored vs `Some(false)`
  in the response) wherever none was recorded.
- The design's fallback for that case is (b): read it back under a claim. That is the double-hold the design itself rejects.
  The C1 stop then probably fires on a Sleeper apply.
- The proposal also says the held list was "already charged". That holds only for REST roots. SQL and static inline roots
  are never charged to a schema unit.

**D2(b) leaves the claim shape open.** `RowsHold.claim` (`domain/connectors/SourceRowsPool.scala:80-84`) throws on a second
waiting claim ("a rows unit makes one waiting claim") and caps a claim at `pool.capacity`. The design says "the estimate is
claimed on a `RowsHold`", but not whether that is one summed claim for every unheld root or one claim per root.
- One hold per root, on the waiting path, would be a hold-and-wait across roots: the kind of deadlock
  `SourceRowsDeadlockSpec` exists to prevent.
- The too-wide check also has to come before `claim`, or the cap turns a too-wide estimate into a full-pool claim.

**Scope against the AC.** The AC says: "the apply path reads what it needs from these roots without an uncharged full
schema parse (or charges it)". I traced a proposal apply over an existing (`sourceId`) root on main:
- `prewrite` → `dryRun` → `PipelineRootDryRun.scala:34-35`: `Spec.Existing` uses `findByIdOwned`, a full parse with no
  charge.
- `write` → `resolveAllRoots` → `ProposalResolveOps.scala:63-67`: `resolveExistingSource` uses `findByIdOwned`, a full
  parse with no charge. It uses only `id` and `kind`.
- `createPipeline` → `PipelineService.create`: two more parses (`PipelineCreateWrites:104`, `:174`).

After this design, such an apply still parses that root twice with no charge (the dry run and the resolve), then once
charged. The ticket's harm ("a Sleeper-sized apply can still peak at about 389.8 MiB, above the 352 MiB pool") therefore
remains on the apply-over-existing-root path. The design moves "other non-create reads" to leftovers. The heap proof
(D3 iii, task 1.3) measures "the create path's peak", not the apply's, so it cannot show the AC is met for an apply.
`resolveExistingSource` is an ownership-only read on the apply path, and D1's new read fixes it at no cost. The driver
brief says to "fix those on this ticket's path".

**The proof plan can go red on main.**
- (i) On main every existing root is read twice per create, and a just-created inline root once on the transactional path,
  so the expected 0/1/0 counts are red.
- (ii) With an open unit on an injected small pool (`sqlRowsClaim` uses the unit's own pool once it is open), main creates
  the pipeline with no claim, so this is red.
- (iii) This is a measurement, so red means "the peak exceeds the pool". Fine.
- The mutations are concrete.
- Gap: (i) must count real parses of the stored column (for example an instrumented column mapper), not calls to
  `findByIdOwned`. Otherwise switching to a differently named method turns it green without proving anything.

### Verdict: REFUTE

### Change Requests

1. **Cover the apply's other reads of the same roots, or escalate the scope.** Extend D1 to
   `ProposalResolveOps.resolveExistingSource` (`ProposalResolveOps.scala:63-67`, needs only `id`/`kind`), and to the validate
   route's `ProposalDryRunOps.validateSourceReference` (`ProposalDryRunOps.scala:90-91`, ownership only). For the dry run's
   `PipelineRootDryRun.Spec.Existing` read (`PipelineRootDryRun.scala:34-35`), which needs the schema, decide one of two
   things and write the decision into design.md:
   - (a) Charge it with the same D2(b) precount-then-claim, as a phase charge released by `releasingPhase` before the write
     phase.
   - (b) If you hold that it is out of this ticket's AC, raise it as an escalation (scope) rather than self-approving it as
     a leftover. The AC names "the apply path".
   Add a spec-delta scenario for "a proposal apply over an existing wide root".
2. **Make the heap proof cover the apply, not only `PipelineService.create`.** D3 (iii) and tasks 1.3/3.2 must measure a
   whole proposal apply over an existing Sleeper-sized stored root (dry run, resolve, create), before and after, and keep
   the existing inline-root Sleeper apply case. Otherwise the AC's "heap proof" proves only part of the path.
3. **Restate D2(a) against the real holders.** Today the apply holds `Vector[InferredFieldResponse]` inside
   `responseForClient`, not the written `Vector[SchemaField]`. `POST /api/pipelines` inline roots hold nothing, because
   `resolveOneRootSourceId` returns only an id and `addRoot` shares it. Pick one and specify it:
   - (a) Thread the written vector out of `CreateSourceEnvelope` (a non-serialised field or a side value) through
     `ResolvedSource` and `resolveOneRootSourceId`, naming the signature changes and the `addRoot` effect.
   - (b) Rebuild `SchemaField(name, type)` from the response, with the rebuild allocation measured in 1.4 and either
     charged or shown inside the held charge.
   Either way, define the "held equals stored" check as equality on what create consumes (`name`, `type`; show that
   `analyzeNodes`/`OutputFieldMappingCheck` ignore `nullable` and `displayName`), so the check does not fall back to (b)
   on every REST root. Correct the proposal's "already charged" claim for SQL and static inline roots.
4. **Pin D2(b)'s claim shape.** Use one hold and one waiting acquisition for the summed estimate of every unheld root in
   the request (or a first claim then non-waiting `grow`s), never a waiting claim while another create-time claim is held.
   Check too-wide (estimate > `pool.capacity`) before `claim`, because `claim` caps at capacity. Say which refusal a
   multi-root create gives when the second root's share does not fit.
5. **Make proof (i) count real parses**, for example by instrumenting the `inferred_schema` column mapping or
   `schemaFieldJsonFormat` reads. Counting repository-method calls is not enough. Say how the counter is observed on the
   lane DB.

### Non-blocking notes
- Task 1.5 should also list `PipelineCreateTransaction`'s `resolveSecondarySourceSchemas` (`findByIdInternal`) and
  `StepReferenceChecks.scala:98` (`findByIdOwned`, reached through `validateStepCrossOwnerRefs`). The planner notes name
  both; make the list explicit in `tasks.md`.
- The `PatchSetApplyForward`, assistant and first-run callers of `PipelineService.create` hold no `ResolvedSource`. State
  that they always take path (b) for existing roots, and that their refusal shape is covered by 2.4.
