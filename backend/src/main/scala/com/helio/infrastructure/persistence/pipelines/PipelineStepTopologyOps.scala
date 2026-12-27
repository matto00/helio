package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.panels.PanelRowLocks
import com.helio.domain._
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import scala.concurrent.Future

private[pipelines] trait PipelineStepTopologyOps { self: PipelineStepRepository =>

  import PipelineStepRepository._

  // ── Tree-ordered reads (HEL-904 task 1.6) ─────────────────────────────────
  //
  // Pure functions over an already-fetched Vector[PipelineStep], walking
  // `parentStepId` links (added additively in task 1.2). Every real row
  // today decodes with `parentStepId = None` (the DB column lands in the
  // V94 migration, task 2.2's backfill) — until that backfill runs, every
  // step is a root-level sibling and `trunkOf` degrades to today's flat
  // position-sorted list, which is intentional: these reads must be safe to
  // call before the migration exists. Once V94 backfills `parent_step_id`
  // from `position`, every pre-existing pipeline becomes a pure trunk (one
  // root child chained by `parentStepId`) and `trunkOf` walks it exactly as
  // `list` does today. Only *new* branches created after P1.2's engine
  // tree-walk ships produce a step with siblings or a non-trunk tail.

  /** The pipeline's trunk: starting from the position-0 root child (`parentStepId
    * = None`), follow the position-0 child at each level. Returns steps in
    * root-to-leaf order. A pipeline with no steps returns an empty Vector.
    *
    * HEL-904 binding ruling (2026-08-31): this walk requires an EXACT
    * `position == 0` match at each level, not merely "the lowest-position
    * child" (`headOption` on `childrenOf`'s ascending sort, which this used
    * to be). The two differ exactly when a node's ONLY child is a
    * migration-created tail (position >= 1, forced by V94's migration DML)
    * and it has no genuine trunk continuation -- `headOption` would
    * wrongly treat that sole, non-zero-position child as "the lowest" and
    * incorrectly extend the trunk into what is actually a tail. Requiring
    * `position == 0` exactly is what "a node with no position-0 child ends
    * the trunk" (the spec's stated rule) actually means.
    *
    * HEL-911 evaluation-1.md CR2 (cycle 2, re-derived sweep): `.find(_.position == 0)`
    * IS a single-child collapse of a now-possibly-plural child set (deleting the Phase-1
    * fence permits 2+ `position == 0` siblings). This is DELIBERATELY KEPT, not converted
    * to return every lane, because `trunkOf` has exactly ONE job -- naming "the" node a
    * scalar, single-anchor caller should use -- and every one of its callers needs a
    * scalar, not a set:
    *
    *   - `PipelineRunSucceededWrites.scala` (the binary-refs write key) and `PipelineStepCreate.scala`
    *     (the default-append anchor, AND the lane-cycle-check ancestor-chain root) all need
    *     ONE deterministic anchor step, not a set of candidates to choose among themselves.
    *   - `InProcessPipelineEngine.executeTree`'s `rows` (CR1, restored above) is defined in
    *     terms of THIS SAME `trunkOf(steps).lastOption` specifically so it never disagrees
    *     with the binary-refs write key -- both read the identical function.
    *   - `PipelineStepRepository.reorderInternal`'s `currentTrunk` (below) validates a
    *     caller-supplied reorder request against exactly this same single chain.
    *
    * "First `position == 0` child, ties broken by DB/Vector order" is therefore a
    * deliberate, documented LEGACY-COMPATIBILITY convention (never a claim that this is
    * the pipeline's only or primary lane) -- a caller that needs to see EVERY lane uses
    * `childrenOf`/`executionOrder` directly, never `trunkOf`. Nothing is silently dropped
    * from the GRAPH by this choice (every step is still reachable via `childrenOf`); what
    * IS narrowed, by design, is which ONE node these five specific scalar-anchor
    * consumers agree to use. */
  def trunkOf(steps: Vector[PipelineStep]): Vector[PipelineStep] = {
    def loop(parent: Option[PipelineStepId], acc: Vector[PipelineStep]): Vector[PipelineStep] =
      childrenOf(steps, parent).find(_.position == 0) match {
        case Some(next) => loop(Some(next.id), acc :+ next)
        case None       => acc
      }
    loop(None, Vector.empty)
  }

  /** Direct children of `parent` (`None` = root), sorted by `position`
    * ascending (sibling order). */
  def childrenOf(steps: Vector[PipelineStep], parent: Option[PipelineStepId]): Vector[PipelineStep] =
    steps.filter(_.parentStepId == parent).sortBy(_.position)

  /** HEL-913 (design.md R4/R10): privileged lookup of every parentless step's `root_id` for a
    * pipeline -- the side-map the ENGINE's root-scoped walk needs (`childrenOfRoot`/`trunkOfRoot`
    * below) to distinguish "attached to root A" from "attached to root B" now that
    * `childrenOf(steps, None)` alone is ambiguous under multi-root. Steps with a non-null
    * `parentStepId` carry no `root_id` (V98's CHECK enforces this) and are absent from the map.
    * DB-column-only for this stage (task 4.4a is deferred -- see files-modified.md); this method
    * is the engine-facing substitute for surfacing `root_id` on the `PipelineStep` domain trait
    * itself, achieving R4's functional contract without the 23-case-class rewrite. */
  def rootIdsOf(pipelineId: PipelineId): Future[Map[PipelineStepId, PipelineRootId]] =
    ctx.withSystemContext(
      stepsTable
        .filter(s => s.pipelineId === pipelineId.value && s.rootId.isDefined)
        .map(s => (s.id, s.rootId))
        .result
    ).map(_.collect { case (id, Some(rid)) => PipelineStepId(id) -> PipelineRootId(rid) }.toMap)

  /** HEL-914 (production N+1 fix, HEL-865's field report -- 220,197-char response on a
    * 25-source/43-pipeline workspace): the multi-pipeline sibling of [[rootIdsOf]] -- one round
    * trip for every id in `pipelineIds` instead of one per id. Privileged (`withSystemContext`),
    * on the SAME basis as the single-id method it replaces in `WorkspaceContextService.assemble`'s
    * loop -- it does NOT itself check ownership, exactly like `rootIdsOf`. The only caller must
    * feed it an id set that is ALREADY owner-scoped (there, `PipelineSummaryResponse.id` values
    * from the owner-scoped `PipelineService.listSummaries` call), never a caller-supplied/
    * unvalidated id set -- see `PipelineRepository.listRootDataSourceIdsInternalBatch`'s matching
    * doc and the HEL-384 near-miss it guards against. */
  def rootIdsOfBatch(pipelineIds: Set[PipelineId]): Future[Map[PipelineId, Map[PipelineStepId, PipelineRootId]]] =
    if (pipelineIds.isEmpty) Future.successful(Map.empty)
    else {
      val ids = pipelineIds.map(_.value)
      ctx.withSystemContext(
        stepsTable
          .filter(s => s.pipelineId.inSet(ids) && s.rootId.isDefined)
          .map(s => (s.pipelineId, s.id, s.rootId))
          .result
      ).map(_.collect { case (pid, id, Some(rid)) => (pid, id, rid) }
        .groupBy(_._1).view.mapValues(_.map { case (_, id, rid) =>
          PipelineStepId(id) -> PipelineRootId(rid)
        }.toMap).map { case (pid, m) => (PipelineId(pid), m) }.toMap)
    }

  /** HEL-913 task 7.6a-i: the single-step counterpart to [[rootIdsOf]]'s bulk/pipeline-wide map
    * -- resolves the ROOT `stepId` ultimately belongs to by walking the `parent_step_id` chain
    * up to its root-level ancestor (`parent_step_id IS NULL`, which alone carries `root_id` per
    * V98's CHECK) via a recursive CTE, then reads that ancestor's `root_id`. Exists so the
    * single-step response call sites (create/update/duplicate/delete-step, patch-set undo/apply)
    * don't each need to load the whole pipeline's step list just to resolve one step's root --
    * `rootIdsOf` is the right tool when a caller already has (or needs) every step; this is the
    * right tool for exactly one. `None` for an unknown `stepId`/`pipelineId` pair (never throws;
    * mirrors this class's existing tolerant-Option convention). */
  def rootIdOfStep(pipelineId: PipelineId, stepId: PipelineStepId): Future[Option[PipelineRootId]] =
    ctx.withSystemContext {
      sql"""
        WITH RECURSIVE ancestor_chain AS (
          SELECT id, parent_step_id, root_id FROM pipeline_steps
            WHERE id = ${stepId.value} AND pipeline_id = ${pipelineId.value}
          UNION ALL
          SELECT ps.id, ps.parent_step_id, ps.root_id
          FROM pipeline_steps ps
          JOIN ancestor_chain ac ON ps.id = ac.parent_step_id
        )
        SELECT root_id FROM ancestor_chain WHERE parent_step_id IS NULL LIMIT 1
      """.as[Option[String]].headOption
    }.map(_.flatten.map(PipelineRootId(_)))

  /** HEL-913 task 7.5/7.5a (R7 phase 2): identifies and DELETES every step belonging to
   *  `rootId` -- the root-level step itself PLUS its ENTIRE descendant subtree (walked via
   *  `parent_step_id`, not just the trunk `childrenOfRoot`/`trunkOfRoot` cover). `outputs`/
   *  `binary_refs` referencing these step ids cascade automatically via their own
   *  `ON DELETE CASCADE` FK to `pipeline_steps(id)` (V94:208-209/425-426) -- NOT explicitly
   *  deleted here. `node_snapshots` does NOT cascade (deliberately FK-free, see V98's header;
   *  design.md R7) and is deleted EXPLICITLY here for both step-bound rows (keyed by
   *  `node_step_id`) and the root's own root-level row (keyed by `root_id`, `node_step_id IS
   *  NULL`) -- per-id `sqlu` calls rather than a single `= ANY(...)` array bind, since Slick's
   *  plain-SQL interpolation has no built-in `SetParameter[Array[String]]` and a pipeline's step
   *  count is never large enough for N+1 here to matter. Returns the removed step ids (for the
   *  caller's own logging/testing, never required by the DBIO chain itself). Composed into the
   *  caller's ONE transaction (`PipelineService.removeRoot`) -- does NOT delete the
   *  `pipeline_roots` row itself (that is `PipelineRootRepository.removeAction`, composed
   *  separately so this method stays table-scoped to `pipeline_steps`/`node_snapshots`). */
  def removeRootCascadeAction(pipelineId: PipelineId, rootId: PipelineRootId, actor: AuthenticatedUser): DBIO[Set[String]] =
    for {
      // HEL-1498: the first write of the root-removal transaction (`PipelineRootWrites.removeRoot` composes this
      // first): lock, in id order, the panels of every Output this root's removal cascades away, including panels
      // on other users' dashboards the acting editor cannot see.
      // HEL-1629: lock (3) after (1) and before the reads below, so the step set they derive cannot move under us.
      // (`RootRemovePanelsFirst` inactive is the deadlock spec's recorded control: (3) before (1).)
      _    <-
        if (locks.active(LockSite.RootRemovePanelsFirst))
          PanelRowLocks.lockForDeletion(roots = Seq(rootId.value)).andThen(locks.lockPipelinesForDelete(LockSite.RootRemove, Seq(pipelineId.value)))
        else
          locks.lockPipelinesForDelete(LockSite.RootRemove, Seq(pipelineId.value)).andThen(PanelRowLocks.lockForDeletion(roots = Seq(rootId.value)))
      // HEL-1707 D2: still owner or editor, right after lock (3) and before any write.
      _    <- PipelineWriteAccess.requireAction(pipelineId.value, actor)
      rows <- stepsTable.filter(_.pipelineId === pipelineId.value).result
      stepIdsUnderRoot = PipelineStepRepository.descendantsOfRoot(rows.toVector, rootId.value)
      _ <- DBIO.sequence(stepIdsUnderRoot.toVector.map { sid =>
        sqlu"DELETE FROM node_snapshots WHERE pipeline_id = ${pipelineId.value} AND node_step_id = $sid"
      })
      _ <- sqlu"DELETE FROM node_snapshots WHERE pipeline_id = ${pipelineId.value} AND root_id = ${rootId.value} AND node_step_id IS NULL"
      _ <- if (stepIdsUnderRoot.nonEmpty) stepsTable.filter(_.id.inSet(stepIdsUnderRoot)).delete else DBIO.successful(0)
    } yield stepIdsUnderRoot

  /** HEL-913 (design.md R4): root-scoped sibling of [[childrenOf]] — the direct, root-level
    * children of `rootId` specifically (`parentStepId IS NULL AND root_id = rootId`), sorted by
    * `position` ascending. `childrenOf(steps, None)` (unchanged, used by every pre-multi-root
    * listing/route call site) returns EVERY root's parentless children mixed together; this
    * scopes to one root, which is what a walk seeded per-root (one `RootKey` per root) needs. */
  def childrenOfRoot(steps: Vector[PipelineStep], rootIdOfStep: Map[PipelineStepId, PipelineRootId], rootId: PipelineRootId): Vector[PipelineStep] =
    steps.filter(s => s.parentStepId.isEmpty && rootIdOfStep.get(s.id).contains(rootId)).sortBy(_.position)

  /** HEL-913 (design.md R10): root-scoped sibling of [[trunkOf]] — walks ONE root's trunk only,
    * via [[childrenOfRoot]] instead of the ambiguous whole-pipeline [[childrenOf]]. */
  def trunkOfRoot(steps: Vector[PipelineStep], rootIdOfStep: Map[PipelineStepId, PipelineRootId], rootId: PipelineRootId): Vector[PipelineStep] = {
    def loop(parent: Option[PipelineStepId], acc: Vector[PipelineStep]): Vector[PipelineStep] = {
      val children = parent match {
        case None     => childrenOfRoot(steps, rootIdOfStep, rootId)
        case Some(id) => childrenOf(steps, Some(id))
      }
      children.find(_.position == 0) match {
        case Some(next) => loop(Some(next.id), acc :+ next)
        case None       => acc
      }
    }
    loop(None, Vector.empty)
  }

  /** Every branch other than the trunk: for each node, every child whose
    * `position != 0` roots its own tail, expanded depth-first. Returns one
    * Vector per tail root, each in root-to-leaf order (mirrors `trunkOf`'s
    * shape for a branch).
    *
    * HEL-904 binding ruling (2026-08-31): filters on `position != 0`
    * explicitly, rather than `drop(1)` on the ascending-sorted sibling list
    * (this used to be `childrenOf(...).drop(1)`, dropping only the lowest-
    * position child). The two differ exactly when a node's ONLY child is a
    * migration-created tail root (position >= 1, no genuine position-0
    * sibling) -- `drop(1)` on a single-element list drops it entirely,
    * silently losing that tail; `filter(_.position != 0)` correctly keeps
    * it, matching `trunkOf`'s companion fix (exact `position == 0`, not
    * "lowest position", decides trunk-vs-tail).
    *
    * HEL-911 evaluation-1.md CR2 (cycle 2, re-derived sweep): `expand`'s inner walk used
    * to be `childrenOf(...).headOption`, a genuine second single-child collapse -- a node
    * MID-tail with two of its own further children (now legal; the Phase-1 fence no longer
    * forbids a `position >= 1` child below a tail) would silently lose every child but the
    * lowest-position one from the returned Vector, with `tailsOf` itself having NO live
    * production caller to notice (`V94OutputsMigrationTrunkOrderSpec`/this file's own spec are the
    * only current callers). Unlike `trunkOf` above, there is no "every caller needs exactly
    * one scalar anchor" argument here to justify keeping the collapse -- `tailsOf`'s whole
    * contract is "every tail, in full" -- so this is fixed outright: `flatMap` over ALL of
    * a node's children rather than `headOption` on the lowest-position one. This can only
    * ADD rows to an already-returned tail's Vector (a genuinely branching tail now reports
    * every one of its own descendants, depth-first, still root-to-leaf per branch) --
    * `PipelineStepRepositoryTreeOrderingSpec`'s existing single-chain-tail assertions are
    * unaffected (a chain has exactly one child at each level, so `flatMap` and `headOption`
    * agree there). */
  def tailsOf(steps: Vector[PipelineStep]): Vector[Vector[PipelineStep]] = {
    def expand(root: PipelineStep): Vector[PipelineStep] =
      root +: childrenOf(steps, Some(root.id)).flatMap(expand)

    val allParents = steps.map(_.parentStepId).distinct
    allParents.flatMap { parent =>
      childrenOf(steps, parent).filter(_.position != 0).map(expand)
    }
  }

  /** Whole-pipeline execution/listing order (HEL-911, design.md Engine contract items
    * 1-2, generalizing the HEL-904 binding ruling above and the pre-HEL-911 shape
    * verbatim below): every "position == 0 child" reference below is now PLURAL -- "the
    * position-0 children" -- rather than singular, and none of them is picked over the
    * others; every one is walked. This is a deliberate, narrower generalization than a
    * from-scratch rewrite: this method is the LISTING/API-facing order (route
    * position/duplicate/reorder semantics -- e.g. "a node's tails list immediately
    * after it, before its trunk-continuation's own descendants" -- were already
    * contractually documented behavior several route specs assert byte-for-byte), so it
    * preserves the pre-HEL-911 emission SHAPE exactly for the common (<=1 position-0
    * child per node) case, and extends it losslessly to 2+ position-0 children rather
    * than inventing a new listing order this ticket's contract never asked for
    * (design.md's Engine contract only binds `InProcessPipelineEngine`'s own walk,
    * realized independently by `structuralRank`/`executeTree` -- not this listing
    * helper). `position` remains a sibling-scoped tiebreaker only, never a
    * whole-pipeline ordering key (see `reorderInternal`).
    *
    * HEL-930's `InvalidGraph` guard against a node having two or more `position == 0`
    * children is REMOVED, not merely relaxed (HEL-911 design.md Engine contract item 1
    * deletes the Phase-1 fence at all three enforcement sites, this being one). The
    * property that guard protected -- never silently drop a sibling by picking one
    * arbitrary child via `.find`/`.headOption` -- is preserved here structurally: EVERY
    * "position == 0" child is now walked via `flatMap` (plural), none singled out via
    * `.find`/`.headOption` and dropped. */
  def executionOrder(steps: Vector[PipelineStep]): Vector[PipelineStep] = {
    def expandBranch(root: PipelineStep): Vector[PipelineStep] =
      root +: childrenOf(steps, Some(root.id)).flatMap(expandBranch)

    def walk(node: PipelineStep): Vector[PipelineStep] = {
      val children      = childrenOf(steps, Some(node.id))
      val tails         = children.filter(_.position != 0).flatMap(expandBranch)
      val trunkChildren = children.filter(_.position == 0)
      node +: (tails ++ trunkChildren.flatMap(walk))
    }

    val rootChildren = childrenOf(steps, None)
    val rootTrunk     = rootChildren.filter(_.position == 0)
    val rootTails     = rootChildren.filter(_.position != 0).flatMap(expandBranch)
    rootTrunk.flatMap(walk) ++ rootTails
  }
}
