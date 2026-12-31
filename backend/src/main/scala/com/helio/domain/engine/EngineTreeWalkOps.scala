package com.helio.domain.engine

import com.helio.domain.model.{AssertionSink, PipelineExecutionContext, PipelineRootId, PipelineStep, PipelineStepId, PipelineStepKind, TruncationSink, WriteBackSink}
import com.helio.domain.steps.{CellWeight, RowBudget, StepConfigError, StringBudget}
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import PipelineRowJson.Row
import scala.concurrent.Future
import scala.util.{Failure, Success}
import scala.collection.mutable

private[engine] trait EngineTreeWalkOps { this: InProcessPipelineEngine =>

  /** HEL-911 (design.md Engine contract items 1-4): the pipeline's DAG evaluation order,
   *  as a stable "structural rank" over parent->child edges ALONE (lane-reference edges
   *  never affect it) -- pure and side-effect-free, no evaluation happens here.
   *
   *  Every node's children are visited in DESCENDING sibling `position` (highest first),
   *  recursively, before returning to the next-lower sibling. This reproduces the P1.2
   *  walk order EXACTLY for a trunk-plus-tails graph: what P1.2 called "evaluate this
   *  node's tails, THEN continue the trunk" is exactly "visit the higher-position
   *  siblings (tails), then the position-0 sibling (trunk continuation), each fully
   *  before the next" -- i.e. this same descending-order preorder DFS, just not
   *  previously named that way. Decision 2's "position ascending is the tiebreak" is the
   *  SORT KEY fed to this traversal (children are compared ascending by position); the
   *  DESCENDING visit order is this traversal's realization of that key, verified against
   *  `InProcessPipelineEngineTreeWalkSpec`'s P1.2 parity fixtures (design.md's required
   *  test) rather than asserted from prose alone. Position 0 is never treated specially
   *  in code -- it is simply the lowest-ranked comparison key, per Engine contract item 2. */
  /** HEL-913 (design.md R3/R4): now ranks EVERY root's tree, in the given `rootIds` order
   *  (the caller's responsibility to have sorted by `position` ascending -- R3's cross-root
   *  tiebreak), each root's own subtree fully before moving to the next root. A pipeline with
   *  exactly one root (today's only real case) produces the byte-identical rank sequence the
   *  pre-multi-root single-argument form did, since there is only one root to visit -- required
   *  for 5.5a's single-root parity. `rootIdOfStep` (from `PipelineStepRepository.rootIdsOf`) is
   *  the side-map that resolves which root each parentless step is attached to, since
   *  `PipelineStep` itself does not carry that field (task 4.4a deferral). */
  private[engine] def structuralRank(
      steps: Vector[PipelineStep],
      rootIds: Vector[String],
      rootIdOfStep: Map[String, String]
  ): Map[NodeKey, Int] = {
    val ranks = mutable.LinkedHashMap.empty[NodeKey, Int]
    var counter = 0
    def childrenOfKey(key: NodeKey): Vector[PipelineStep] = key match {
      case RootKey(rid) => steps.filter(s => s.parentStepId.isEmpty && rootIdOfStep.get(s.id.value).contains(rid))
      case StepKey(sid) => steps.filter(_.parentStepId.exists(_.value == sid))
    }
    def visit(key: NodeKey): Unit = {
      ranks(key) = counter
      counter += 1
      childrenOfKey(key).sortBy(s => -s.position).foreach(c => visit(StepKey(c.id.value)))
    }
    rootIds.foreach(rid => visit(RootKey(rid)))
    ranks.toMap
  }

  /** HEL-911 (design.md Engine contract, replaces P1.2's trunk/tail `executeTree`): a
   *  general topological DAG walk. Any node may have any number of step children
   *  (lanes); a `join`/`union`/`lookup` step whose `secondaryInput` is `lane`-kind adds
   *  an extra dependency edge (referenced-node -> rejoin-step) alongside the ordinary
   *  parent->child edge. A node is evaluated once BOTH its parent's frame is known AND
   *  (if it has one) its lane dependency's frame is known; among nodes simultaneously
   *  ready, the lowest `structuralRank` (Decision 2's position-ascending tiebreak,
   *  realized as this ranking) goes first. This is Kahn's algorithm with `structuralRank`
   *  as the tie-break priority: with no lane edges, dependencies are pure tree edges and
   *  this reduces EXACTLY to `structuralRank`'s own order (the P1.2 parity requirement).
   *
   *  A disabled node (Decision 7, unchanged from P1.2) is transparent: never evaluated,
   *  its incoming frame passes through unchanged, and it gets no `stepCounts` entry. A
   *  lane reference to a disabled node resolves to that pass-through frame automatically,
   *  since `nodeOutcomes` records it under the disabled node's own key regardless.
   *
   *  If no ready node remains while unevaluated nodes do, that is a cycle or a dangling/
   *  foreign lane reference that reached the table by some path other than
   *  `PipelineService`'s write-time check -- rejected defensively with [[LaneReferenceError]]
   *  (Engine contract items 6a/7's run-time arm), never by silently picking a node.
   *
   *  `persist` has no effect here -- this method never writes anything; it exists purely to let
   *  `PipelineRunService` share ONE code path for both a live run and a dry run (Decision 5), the
   *  persistence branch lives entirely in the caller. */
  /** HEL-913 (design.md R4/R10): `rootFrames` replaces the single `rows` argument -- one
   *  `(rootId, initialRows)` pair per pipeline root, ORDERED by `position` ascending (R3's
   *  cross-root tiebreak; the caller's responsibility, mirroring `PipelineRootRepository`'s own
   *  `sortBy(_.position)` reads). `rootIdOfStep` (`PipelineStepRepository.rootIdsOf`) resolves
   *  which root each parentless step belongs to. A single-root pipeline (today's only real case)
   *  passes a one-element `rootFrames` and produces the byte-identical walk the pre-multi-root
   *  single-`rows` signature did (5.5a's required parity). */
  def executeTree(
      rootFrames: Vector[(String, Seq[Row])],
      steps: Vector[PipelineStep],
      stepRepo: PipelineStepRepository,
      rootIdOfStep: Map[PipelineStepId, PipelineRootId],
      dataSourceRepo: DataSourceRepository,
      assertionSink: AssertionSink = new AssertionSink,
      truncationSink: TruncationSink = new TruncationSink,
      onNodeProgress: (NodeKey, Long) => Unit = (_, _) => (),
      writeBackSink: WriteBackSink = new WriteBackSink,
      // HEL-1108 (design.md D2/C11): the pipeline owner, forwarded into `makeContext` below so
      // every AI step evaluated by this tree walk carries it through to the gate.
      ownerUserId: Option[String] = None,
      // HEL-1630 (design.md D2): the draft preview's seams, each defaulted to today's behaviour so no existing caller
      // changes. `contextTransform` rewrites the engine-built context (it keeps the live `resolveLane`); `externalLanes`
      // are frames for lane references to steps outside `steps`; `onNodeFrame` sees every node's frame as it lands;
      // `onNodeError`, when set, isolates a node's own evaluation failure (its dependents are pruned and the walk
      // continues) instead of failing the walk; `shouldContinue` is polled before each node and, when false, fails the
      // walk with [[DraftPreviewCancelled]].
      contextTransform: PipelineExecutionContext => PipelineExecutionContext = identity,
      externalLanes: Map[String, Seq[Row]] = Map.empty,
      onNodeFrame: (NodeKey, Seq[Row]) => Unit = (_, _) => (),
      onNodeError: Option[(PipelineStep, Throwable) => Unit] = None,
      shouldContinue: () => Boolean = () => true,
      // HEL-1630 (evaluation-1 CR1): when set, a node's frame is dropped from `nodeOutcomes` as soon as no unevaluated child, no
      // unevaluated lane dependent and no member of this set still needs it, so a long chain holds about two frames instead
      // of all of them. `None` (every run and the saved preview) keeps every frame, as today.
      retainOnly: Option[Set[NodeKey]] = None,
      // HEL-1660 (design.md D4): the draft preview's walk order (a node nothing depends on goes before one that does). A run keeps
      // `structuralRank` so side-effecting steps (upsertsource writes, assertions, AI calls) keep their order.
      leafFirst: Boolean = false,
      // HEL-1660 (design.md D3a): set only by the run backend. It keeps the trunk terminal out of release (the run reads it after the
      // walk), and keeps charged in the tally the frames a run still holds by another route: every root frame (`rootFrames`, the
      // backend's `loaded`) and every frame an enabled upsertsource step stored in its `writeBackSink` until `applyWriteBacks`.
      runRetention: Boolean = false
  ): Future[TreeWalkResult] = {
    require(rootFrames.nonEmpty, "executeTree requires at least one root frame (design.md R1: every pipeline has at least one root)")
    val rootIdOfStepStr: Map[String, String] = rootIdOfStep.map { case (sid, rid) => sid.value -> rid.value }
    val rootIds: Vector[String] = rootFrames.map(_._1)
    val ranks   = structuralRank(steps, rootIds, rootIdOfStepStr)
    val laneDep: Map[String, Option[String]] = steps.map(s => s.id.value -> InProcessPipelineEngine.laneDependencyOf(s)).toMap
    val byId: Map[String, PipelineStep] = steps.map(s => s.id.value -> s).toMap

    // HEL-911 (design.md Engine contract items 6a/7, run-time defensive arm): reject a
    // dangling/foreign/self/ancestor lane reference BEFORE any step evaluates, never by
    // silently dropping it or letting a plain Kahn's-cycle check catch it -- referencing
    // one's own ancestor is not a graph-theoretic cycle in the dependency-edge sense (the
    // ancestor is already guaranteed evaluated first via the ordinary parent chain), so it
    // needs its own explicit check rather than relying on `loop`'s "no ready node remains"
    // fallback below (which only catches a reference to one's own DESCENDANT). Same-pipeline
    // membership is automatic here -- `steps` is already scoped to one pipeline by the
    // caller -- so "does not exist" collapses to "not present in `byId`" for this defensive
    // arm; `PipelineService.validateLaneReference` performs the real cross-pipeline check at
    // write time, where a foreign id is actually reachable.
    def ancestorIdsOf(s: PipelineStep): Set[String] = {
      def loop(cur: Option[PipelineStepId], acc: Set[String]): Set[String] = cur match {
        case None => acc
        case Some(pid) =>
          byId.get(pid.value) match {
            case Some(p) => loop(p.parentStepId, acc + p.id.value)
            case None    => acc
          }
      }
      loop(s.parentStepId, Set.empty)
    }
    val laneViolation: Option[LaneReferenceError] = steps.iterator.flatMap { s =>
      laneDep.getOrElse(s.id.value, None).flatMap { dep =>
        if (dep == s.id.value)
          Some(LaneReferenceError(s"Step '${s.id.value}' cannot reference itself as a lane input."))
        else if (!byId.contains(dep) && !externalLanes.contains(dep))
          Some(LaneReferenceError(s"Step '${s.id.value}' references lane step '$dep', which does not exist in this pipeline."))
        else if (ancestorIdsOf(s).contains(dep))
          Some(LaneReferenceError(s"Step '${s.id.value}' references lane step '$dep', which is its own ancestor (cycle)."))
        else None
      }
    }.nextOption()

    if (laneViolation.isDefined) return Future.failed(laneViolation.get)

    // Mutable per-run state, closed over by `resolveLane` below so a step's lane
    // resolution always reads the CURRENT in-progress nodeOutcomes map (design.md Engine
    // contract item 8) without re-evaluating anything and without threading it through
    // every recursive call's argument list. HEL-913: seeded with ONE entry per root (RootKey),
    // not a single `None` sentinel.
    var nodeOutcomes: Map[NodeKey, NodeOutcome] =
      rootFrames.map { case (rid, rows) => (RootKey(rid): NodeKey) -> NodeOutcome(rows, rows.size.toLong) }.toMap ++
        externalLanes.map { case (sid, rows) => (StepKey(sid): NodeKey) -> NodeOutcome(rows, rows.size.toLong) }
    var evaluatedIds: Set[NodeKey] = rootIds.map(rid => RootKey(rid): NodeKey).toSet ++ externalLanes.keys.map(sid => StepKey(sid): NodeKey)
    var counts: Map[String, Long] = Map.empty

    val baseCtx = makeContext(dataSourceRepo, assertionSink, truncationSink, stepId => nodeOutcomes.get(StepKey(stepId)).map(_.rows), writeBackSink, ownerUserId, truncationSink.paging)
    val ctx     = contextTransform(baseCtx)
    // HEL-1987: a transform that replaced `loadSource` (the draft preview's stand-in, which refuses every read) keeps it: a node must not swap in a real loader.
    val sourceLoaderReplaced = ctx.loadSource ne baseCtx.loadSource

    rootFrames.foreach { case (rid, rows) => onNodeProgress(RootKey(rid), rows.size.toLong) }

    // HEL-913 (design.md R5/R11, task 6.2/6.2a), HEL-914 D5: the runtime graph path from a
    // step's originating root to itself, `root:<rootId> > s1 > s4` (R5's format) -- extracted
    // to `RuntimeGraphPath` so this is the ONE implementation (design.md §D5), reused verbatim
    // by concise `analyze_pipeline` and the workspace-context lane tree.
    val graphPath = RuntimeGraphPath.build(steps, rootIds, rootIdOfStepStr)
    def buildLanePath(step: PipelineStep): String = graphPath.pathOf(step)

    // HEL-1630 (owner ruling C6, C7): what the walk holds, in cells with text priced by length (see [[LiveCellTally]]), kept beside
    // `nodeOutcomes` and trimmed with it. Only maintained when the context carries a live-cell budget (`maxLiveCells`); a direct
    // engine call without one never touches it.
    val tally = new LiveCellTally
    if (ctx.maxLiveCells.isDefined) nodeOutcomes.values.foreach(o => tally.add(o.rows))

    // HEL-905 (design.md Decision 7): a disabled node is transparent -- it is never
    // evaluated; its incoming frame passes through unchanged.
    def evalNode(step: PipelineStep, currentRows: Seq[Row]): Future[Seq[Row]] =
      if (!step.enabled) Future.successful(currentRows)
      else {
        // HEL-1987 D4: a join/union/lookup reads at most one secondary, and the walk evaluates one node at a time, so each node gets its own
        // rows unit (claimed by the secondary load, under the run's claim budget) held until this node's future completes, success or failure.
        val hold = newRunHold(truncationSink.claimBudget)
        val nctx = nodeContext
        val nodeCtx = if (sourceLoaderReplaced) nctx else nctx.copy(loadSource = secondaryLoader(dataSourceRepo, truncationSink, truncationSink.paging)(hold))
        evalOneStep(currentRows, step, nodeCtx, buildLanePath)
          .transform { r => hold.close(); r.foreach(rows => truncationSink.observeRows(rows.size.toLong)); r }
      }

    // HEL-1630 (owner ruling C7), HEL-1660 (owner ruling 4): with a live-cell budget the node's context carries a text budget whose
    // running total is what the request or run has left under it (the parent is still retained, so `held` includes it), so a
    // compute/stringops step stops WHILE it emits instead of after it has allocated the frame. Without one the node gets `ctx` itself.
    def nodeContext: PipelineExecutionContext =
      (ctx.maxLiveCells, ctx.maxStringChars) match {
        case (Some(budget), Some(maxChars)) =>
          ctx.copy(stringBudget = Some(new StringBudget(maxChars, math.max(0L, budget - tally.held) * CellWeight.BytesPerCell, ctx.limitLabel)))
        case _ => ctx
      }

    // HEL-913 (design.md R4): a parentless step's "parent" is now its OWN root (RootKey), not a
    // single shared `None` sentinel -- resolved via `rootIdOfStepStr`, which is populated for
    // every parentless step (V98's CHECK guarantees this) and empty for every parented one.
    def parentKey(s: PipelineStep): NodeKey = s.parentStepId match {
      case Some(pid) => StepKey(pid.value)
      case None      => RootKey(rootIdOfStepStr.getOrElse(s.id.value, rootIds.head))
    }

    def isReady(s: PipelineStep): Boolean =
      evaluatedIds.contains(parentKey(s)) &&
        laneDep.getOrElse(s.id.value, None).forall(dep => evaluatedIds.contains(StepKey(dep)))

    // Draft walk order: a node that nothing depends on (no child, no lane dependent) goes before any node that does, so a node's
    // leaf children finish before the walk descends and a comb never keeps its whole spine alive. Ties keep `structuralRank`.
    val hasDependents: Set[String] = steps.flatMap(s => s.parentStepId.map(_.value).toVector ++ laneDep.getOrElse(s.id.value, None).toVector).toSet

    // HEL-911 evaluation-1.md CR1 (cycle 2), extended by HEL-913 R10: `rows` MUST keep meaning
    // the TRUNK TERMINAL's frame, not "whatever was evaluated last in structuralRank order" --
    // and under multi-root, specifically the LOWEST-POSITIONED root's trunk (R10's tiebreak),
    // never an arbitrary root's. Five call sites (PipelineRunService's SSE row count,
    // `pipelines.last_run_row_count`, `pipeline_runs.row_count`, and -- critically --
    // `binaryRefRepo.overwriteForNode` keyed by `trunkOfRoot(...).lastOption`) depend on `rows`
    // being the SAME node that identifies, or binary refs get keyed to one node and extracted
    // from another (R10's explicit agreement requirement). `rootFrames.head` is the
    // lowest-positioned root because the caller sorts by position ascending.
    val lowestRootId = rootFrames.head._1
    val trunkTerminalId: Option[String] =
      stepRepo.trunkOfRoot(steps, rootIdOfStep, PipelineRootId(lowestRootId)).lastOption.map(_.id.value)
    // The node `trunkRows` below reads: the trunk terminal, or the lowest root when it has no trunk steps.
    val terminalKey: NodeKey = trunkTerminalId.fold[NodeKey](RootKey(lowestRootId))(StepKey(_))

    // HEL-1660 (design.md D3a): frames a run still holds by another route, so releasing them from `nodeOutcomes` must not remove their
    // cells from the tally. Root frames are reachable through `rootFrames` for the whole walk; an enabled upsertsource step's input
    // (and its identical output) sits in the `writeBackSink` until `applyWriteBacks`.
    var heldElsewhere: Set[NodeKey] = if (runRetention) rootIds.map(rid => RootKey(rid): NodeKey).toSet else Set.empty

    def releaseConsumed(remaining: Vector[PipelineStep]): Unit =
      retainOnly.foreach { keep =>
        val kept0 = if (runRetention) keep + terminalKey else keep
        val needed: Set[NodeKey] =
          kept0 ++ remaining.flatMap(s => parentKey(s) +: laneDep.getOrElse(s.id.value, None).map(d => StepKey(d): NodeKey).toVector)
        val (kept, dropped) = nodeOutcomes.partition { case (k, _) => needed.contains(k) }
        nodeOutcomes = kept
        if (ctx.maxLiveCells.isDefined) dropped.foreach { case (k, o) => if (!heldElsewhere.contains(k)) tally.remove(o.rows) }
      }

    def loop(remaining: Vector[PipelineStep]): Future[Unit] =
      if (remaining.isEmpty) Future.successful(())
      else {
        val ready = remaining.filter(isReady)
        if (ready.isEmpty)
          Future.failed(LaneReferenceError(
            "Cyclic or unresolved lane reference among pipeline steps: " + remaining.map(_.id.value).mkString(", ")
          ))
        else {
          val next =
            if (leafFirst)
              ready.minBy(s => (if (hasDependents.contains(s.id.value)) 1 else 0, ranks.getOrElse(StepKey(s.id.value), Int.MaxValue)))
            else ready.minBy(s => ranks.getOrElse(StepKey(s.id.value), Int.MaxValue))
          val rest = remaining.filterNot(_.id.value == next.id.value)
          if (!shouldContinue()) Future.failed(new DraftPreviewCancelled)
          else {
            val parentFrame = nodeOutcomes.get(parentKey(next)).map(_.rows).getOrElse(rootFrames.head._2)
            // The failure arms see ONLY this node's own evaluation: anything thrown by the success arm (the frame
            // hooks, a poll of `shouldContinue`) fails the walk, never an isolated node.
            evalNode(next, parentFrame).transformWith {
              case Success(nextFrame) =>
                draftViolation(next, nextFrame, ctx) match {
                  case Some(cause) => if (onNodeError.isDefined) isolate(next, cause, rest) else Future.failed(cause)
                  case None =>
                    val key: NodeKey = StepKey(next.id.value)
                    nodeOutcomes = nodeOutcomes.updated(key, NodeOutcome(nextFrame, nextFrame.size.toLong))
                    // An enabled node's frame was added by the memory check; a disabled node passes its input through unchecked.
                    if (ctx.maxLiveCells.isDefined && !next.enabled) tally.add(nextFrame)
                    evaluatedIds = evaluatedIds + key
                    if (runRetention && next.enabled && next.kind == PipelineStepKind.UpsertSource) heldElsewhere = heldElsewhere + key + parentKey(next)
                    if (next.enabled) counts = counts.updated(next.id.value, nextFrame.size.toLong)
                    onNodeProgress(key, nextFrame.size.toLong)
                    // The frame hook runs while the parent is still retained, so a measurement taken there sees the true peak.
                    onNodeFrame(key, nextFrame)
                    releaseConsumed(rest)
                    loop(rest)
                }
              case Failure(ex) if onNodeError.isDefined => isolate(next, ex, rest)
              case Failure(ex)                           => Future.failed(ex)
            }
          }
        }
      }

    // HEL-1630: the draft preview's post-node checks (row ceiling backstop, then the frame guard); both are inert when the
    // context carries neither, i.e. for every run and the saved preview.
    def draftViolation(step: PipelineStep, frame: Seq[Row], ctx: PipelineExecutionContext): Option[Throwable] =
      if (!step.enabled) None
      else {
        val tooBig = ctx.maxNodeRows.filter(frame.size > _).map(max => RowBudget.backstop(frame.size, max, ctx.limitLabel))
        val guarded = tooBig.orElse(ctx.frameGuard.flatMap(_(frame)).map(reason => new StepConfigError(reason)))
        val bad     = guarded.orElse(memoryViolation(frame, ctx))
        bad.map(e => StepExecutionException.from(step.id.value, step.kind, e, buildLanePath(step)))
      }

    // HEL-1630 (owner ruling C6): the retained frames plus this node's output must fit the live-cell budget; the parent is still
    // retained at this point, so the total is the peak the walk is about to hold. A frame that fits stays added to the tally.
    def memoryViolation(frame: Seq[Row], ctx: PipelineExecutionContext): Option[Throwable] =
      ctx.maxLiveCells.flatMap { budget =>
        if (tally.tryAdd(frame, budget)) None
        else Some(new StepConfigError(InProcessPipelineEngine.MemoryLimitMessage(budget, ctx.limitLabel)))
      }

    // HEL-1630: record `failed`'s error, drop everything that depends on it, and keep walking the rest.
    def isolate(failed: PipelineStep, ex: Throwable, rest: Vector[PipelineStep]): Future[Unit] = {
      onNodeError.foreach(_(failed, ex))
      val pruned = InProcessPipelineEngine.dependentsClosure(steps, Set(failed.id.value))
      val left = rest.filterNot(s => pruned.contains(s.id.value))
      releaseConsumed(left)
      loop(left)
    }

    loop(steps).map { _ =>
      val trunkRows = trunkTerminalId
        .flatMap(id => nodeOutcomes.get(StepKey(id)))
        .orElse(nodeOutcomes.get(RootKey(lowestRootId)))
        .map(_.rows)
        .getOrElse(Seq.empty)
      TreeWalkResult(trunkRows, counts, nodeOutcomes)
    }
  }

  /** HEL-814 D3: the step kind's required-config problems, derived from the
   *  step's own typed config re-encoded to raw text via its companion. Going
   *  through `encodeConfig(step.configValue)` rather than reaching for the
   *  protocol layer's codec keeps the check inside `com.helio.domain`, and
   *  guarantees the run path evaluates the predicate against exactly the
   *  representation `validateStepConfig(kind, rawConfig)` uses on the analyze
   *  side. An unknown kind yields no problems — that case is already reported
   *  as "Unknown op" by analyze and cannot be persisted. */
  private[engine] def requiredConfigProblems(step: PipelineStep): Vector[String] =
    PipelineStep.companionFor(step.kind) match {
      case Right(c) => c.requiredConfigProblems(c.encodeConfig(step.configValue))
      case Left(_)  => Vector.empty
    }
}
