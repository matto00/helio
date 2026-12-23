## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed against the worktree at HEAD 44937da21425cb58ff242a69e5c07d8a536ac31f (= main; the change dir is untracked).
Paths below are under `backend/src/main/scala/com/helio/` unless stated otherwise.

### What I verified (with evidence)

**Round-1 change requests, one by one**

- **CR1 (cover the apply's other reads): partly resolved.**
  - `ProposalResolveOps.resolveExistingSource` (`:63-67`) and `ProposalDryRunOps.validateSourceReference` (`:87-91`) are
    now on D1. Both use only `id`/`kind` or `Some`/`None`, and `withoutSchema` (`DataSourceRepository.scala:45-48`)
    projects every column except `inferred_schema`, so D1 serves them.
  - The dry run's `Spec.Existing` read is charged under D2, option (a). A spec scenario exists.
  - New gap (CR-A below): the spec delta now promises the same for **patch-set** applies, and the design does not cover them.
- **CR2 (heap proof over the whole apply): resolved in form.** D4 and task 1.3 measure dry run, resolve, create and run
  over an existing Sleeper-sized root, plus the inline-root case. But the expected "after" outcome cannot happen (CR-B).
- **CR3 (restate D2(a) against the real holders): resolved.**
  - I verified D3's premise. `DataSourceWriteOps.upsertInferredSchema` (`:147-155`) updates, reads back through
    `withoutSchema`, and maps with `domainWithSchema(_, schema)`. The returned `DataSource` carries the written
    `Vector[SchemaField]` itself, and `fields` is also in scope at `CreateSourceEnvelope.scala:93`.
  - `createStatic` returns `source.copy(inferredSchema = inferredSchema)` (`DataSourceWriteBackOps.scala:34`), so the
    static list is available too. It is not on a `CreateSourceResponse`, so the static branch threads `ds.inferredSchema`
    directly (see notes).
  - `ResolvedSource` (`PipelineProposalService.scala:182-195`), `resolveOneRootSourceId` (`PipelineRootWrites.scala:39`),
    `createRootSources` (`PipelineCreateWrites.scala:152-167`) and `ProposalCreateOps.createPipeline` (`:17-36`) are the
    right seams, and `addRoot` only consumes the id.
  - The "already charged" claim is corrected for SQL and static. HEL-2215's `heldBytes` includes the written vector for
    saving callers (archive `design.md:97-98`), so "REST list already charged" holds.
  - Feasible without changing the JSON, with one caveat (non-blocking note 1).
- **CR4 (pin the claim shape): resolved for the step's own roots.** D2 uses one summed claim per step, checks too-wide
  before `claim` (which caps at `pool.capacity`, `SourceRowsPool.scala:80-84`), and refuses the whole step as busy naming
  no root. It does not address the step's *other* waiting acquisitions (CR-C).
- **CR5 (count real parses): resolved.** A single mapped column exists at `DataSourceRepository.scala:251`, and
  `inferred_schema` is declared at `:284`. An `AtomicLong` there counts real decodes, and `withoutSchema` never touches it.

**D4's before/after parse table on main.** I traced each row.
- Simple `POST`: `checkRootsReadOnly` `:104`, then `PipelineWriteOps.scala:61`. Main does 2 parses.
- Transactional: `:104` + `:174`. Main does 2. `PipelineCreateTransaction:60` reads secondaries only, via `findByIdInternal`.
- Proposal apply with Outputs over an existing root: dry run `PipelineRootDryRun:35` + resolve `ProposalResolveOps:64` +
  create 2. Main does 4.
- Apply over an inline root: create's `:104` + `:174`. Main does 2.
- Transactional `POST` with an inline root: `:174` only. Main does 1.

The "before" column is right on main. Caveat: the dry run reads `Spec.Existing` even when the proposal has no steps or
Outputs (`ProposalDryRunOps:37-47`: the fold runs before `indices` is checked). The table's apply row therefore holds only
for a proposal with Outputs, and the design never says what the dry run does without them (CR-D).

### Verdict: REFUTE

### Change Requests

1. **(CR-B, blocking) D2 refuses the ticket's own motivating case: an existing Sleeper root is always "too wide".**
   - HEL-2215 measured parsing a Sleeper-sized stored `inferred_schema` at 375.3 MiB (read-back parse) and 389.8 MiB (run
     root read). See archive `design.md:39`, and `DataSourceRepository.scala:43`, which says "parses to ~375 MiB". Both
     are above the 352 MiB pool before the 1.10 margin (412.8 / 428.8 with it).
   - D2 claims an estimate of that same parse, fitted at >= 1.10, and refuses when it exceeds `pool.capacity`. So on an
     empty pool, every create with steps or Outputs over an existing Sleeper root is refused too-wide, and so is every
     proposal apply with Outputs over one (its dry run).
   - Today that works whenever the heap happens to have room. So the change turns a possible OOM into a deterministic
     functional regression on the ticket's own data set. HEL-2215 treated "a Sleeper apply would be refused on an EMPTY
     pool" as unacceptable (archive `measurements.md:46`), and that is why D7/D8 exist.
   - The design contradicts itself here: D4 expects "After: peak inside the claims and the pool" for the existing-root
     Sleeper apply, and the spec scenario "A proposal apply over an existing wide root" expects "the apply's response is
     the same as before". Neither can hold if D2 refuses first.
   - C1's stop rule does not catch it: C1 stops only on a peak exceeding its claim, or on the *inline*-root apply being
     refused.
   - Required, in design.md:
     - State the expected Sleeper estimate from HEL-2215's numbers.
     - Then do one of the following:
       - (a) Read only what create and the dry run consume. That is field `name` and `type` (D3 already asserts
         `nullable`/`displayName` are ignored), for example as a SQL projection over `jsonb_array_elements` instead of
         decoding the whole column into an AST. Its peak is measured in 1.4 and must fit the pool for Sleeper.
       - (b) Raise an escalation for an owner ruling that refusing these creates and applies over existing Sleeper-wide
         roots is acceptable.
     - Add a C1 stop: "a create with Outputs, or a proposal apply with Outputs, over an existing Sleeper-sized root is
       refused on an empty pool".
     - Do not reject a cheaper read on the grounds that it is "still uncharged". Any read can be claimed the same way.
2. **(CR-C, blocking) Pin where the D2 hold sits relative to the step's other waiting acquisitions.**
   - The dry run folds roots in order (`ProposalDryRunOps:37-42`, and the same in `PatchSetPipelineResolvers:145-152`).
     An inline SQL root waits through `unit.sqlRowsClaimOr(sqlRowsClaim)` (`SourceService.scala:267`) while the unit is
     not open. An inline REST root opens the unit, whose first open is a waiting claim (`SchemaUnit.scala:124-134`).
   - If the "sum every root in the step, claim once" hold is taken before those roots are processed and kept until the
     phase ends, then the request holds one pool claim while it waits for another. The D2 claim comes from
     `SqlRowsClaim.default` when the unit is not open, and that path is not registered with `SchemaSiblings`, so the unit
     still believes it is "first" and waits. That is the hold-and-wait that HEL-2215 C3 and `RowsHold`'s C1 forbid.
   - The spec delta makes this worse. It says "nothing SHALL have been written" on refusal, which pushes the create path's
     claim *before* `createRootSources` (inline SQL/REST creation, also waiting acquisitions). Its own scenario, by
     contrast, only requires that nothing be "left behind". In an apply, inline roots are always written in resolve
     before create's claim.
   - Required:
     - State that in each step the D2 claim is taken only after every other acquisition of that step has finished. In
       the dry run that means after the fold's inline fetches (precount and ownership can stay in the fold). On the create
       path that means after `createRootSources`, where `lookupOwnedRoots` is today.
     - Change the spec paragraph's "nothing SHALL have been written" to "nothing SHALL be left behind (inline sources this
       call created are removed)", matching the scenario and the existing compensation/rollback.
     - Add a spec for an apply with an inline SQL root plus an existing wide root on a busy pool. It must show a refusal or
       success, never a hang.
3. **(CR-A, blocking) The spec covers patch-set applies, but the design does not.**
   - The ADDED requirement's first paragraph names "patch-set ... apply that creates one" in the ownership-without-column-
     list rule.
   - A patch-set create runs `PatchSetPipelineResolvers` inside `resolveChecked` on every apply
     (`PatchSetApplyService.scala:87`). It does an ownership read with a full parse at `PatchSetPipelineResolvers.scala:124`,
     and an uncharged `Spec.Existing` parse through the shared `PipelineRootDryRun.rootSchema` whenever the create has
     steps or Outputs (`:145-161`).
   - Neither site is in D1, D2, the proposal's Impact list or the tasks. As written, the implementation would violate its
     own spec delta.
   - Also, D2 says "the dry run's `Spec.Existing` roots" without saying whether the change lives in the shared
     `PipelineRootDryRun` (which then also changes the patch-set resolver, but per root, not per step) or only in
     `ProposalDryRunOps`.
   - Required: do one of the following.
     - (a) Extend D1 to `PatchSetPipelineResolvers:124` and D2 to its `rootSchemas()`, add both to Impact/tasks, and add
       a patch-set row to D4's table and to the claim spec.
     - (b) Narrow the spec delta to the routes the design actually covers, and list the patch-set resolver as a reported
       leftover in task 1.5. Because the AC says "the apply path", choosing (b) needs an escalation, not a self-approved
       leftover.
4. **(CR-D) Say what the dry run reads when the proposal has no steps or Outputs.**
   - The spec says "A step that needs no column list SHALL read none". On main the dry run reads `Spec.Existing` regardless
     (`ProposalDryRunOps:37-47`), so a D2 claim there would refuse (or wait on) an apply that needs no list.
   - State that the dry run defers existing-root reads until `indices` is `Some` and skips them otherwise. Split D4's apply
     row into "with Outputs" and "without".

### Non-blocking notes
1. `CreateSourceResponse` is serialised with `jsonFormat4(CreateSourceResponse.apply)` (`DataSourceProtocol.scala:118`),
   and `SchemaShells.created` (`api/routes/SchemaShells.scala:86-95`) uses `r.copy(...)` and writes through that format.
   A fifth constructor field does not compile against `jsonFormat4`. If it is put in a second parameter list as a `val`,
   spray's field-name extraction counts it unless it is `@transient`. It also enters case-class equality used by existing
   specs. Name the mechanism in D3: a second parameter list with `@transient`, a hand-written 4-field format, or a wrapper
   returned beside the response. The JSON byte spec will catch a wrong choice, but the choice is not trivial.
2. D3 says "SQL and static inline saves set it the same way". Static does not go through `CreateSourceEnvelope` or
   `CreateSourceResponse` (`createStatic` returns a `DataSource`). Say that the static branch takes `ds.inferredSchema`
   directly.
3. A REST inline root whose save returned the busy `fetchError` (`CreateSourceEnvelope.scala:98`) has no written list.
   Say that it passes none and that create reads its (empty) stored list under D2, or passes `Vector.empty`.
4. `SqlRowsClaim.newUnit()` is `private[connectors]`. Building the step's `RowsHold` from `unit.sqlRowsClaim` needs either
   `new RowsHold(c.pool, c.budget())` or a visibility change. If the latter, name it among the shared HEL-2215 helpers.
5. The parse counter is process-global. Specs that share the forked JVM can increment it concurrently. Assert on deltas
   inside a serial suite, or key the counter by source id.
6. `PipelineRootWrites.attachRoot` (`:111`, `addRoot`) and `FirstRunDashboardService.build` (`:55`) still parse through
   `findByIdOwned`. They are correctly out of scope, but list them in 1.5.

### Re-verification of the original premise
The ticket's two parses (`PipelineCreateWrites.scala:104`, `:174`) and the simple path's `PipelineWriteOps.scala:61` are
as stated, at HEAD 44937da21. I re-read each site; no reading was anomalous.
