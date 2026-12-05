package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.domain._
import com.helio.domain.model._
import com.helio.domain.steps.UpsertSourceConfig
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success}

/** Persistence layer for `pipeline_steps`.
 *
 *  The on-disk shape (`id, pipeline_id, position, op, config, enabled,
 *  created_at, updated_at` — config stored as JSON text) is unchanged except
 *  for `enabled` (HEL-412, V86, `NOT NULL DEFAULT true`). CS2c-3a moves the
 *  typed-ADT dispatch into `rowToDomain` / `domainToRow`: the repo speaks
 *  [[PipelineStep]] sealed-trait values across its public API, and reads /
 *  writes the typed `*Config` via [[PipelineStepConfigCodec]].
 *
 *  HEL-265 CS2: every public method takes the caller identity and JOINs to
 *  `pipelines.owner_id` so the parent pipeline's ACL gates access. Steps
 *  inherit ACL from their parent pipeline; there is no separate `owner_id`
 *  column on `pipeline_steps`. */
class PipelineStepRepository(
    private[pipelines] val ctx: DbContext,
    private[pipelines] val locks: PipelineDefinitionLocks = PipelineDefinitionLocks.Enforced
)(implicit private[pipelines] val ec: ExecutionContext)
    extends PipelineStepUpsertOps
    with PipelineStepWriteOps
    with PipelineStepSpliceOps
    with PipelineStepReorderOps
    with PipelineStepDeleteOps
    with PipelineStepTopologyOps {

  import PipelineStepRepository._

  private[pipelines] val stepsTable     = TableQuery[PipelineStepTable]
  private[pipelines] val pipelinesTable = TableQuery[PipelineRepository.PipelineTable]
  private[pipelines] val rootsTable     = TableQuery[PipelineRootRepository.PipelineRootTable]
  private[pipelines] val permTable      = TableQuery[ResourcePermissionRepository.ResourcePermissionTable]

  // HEL-1101 task 3.4: needed only for its `findReadEdgesVisibleTo` query (`PipelineCycleGuard`'s
  // graph read). `lazy` -- see `PipelineRootRepository.stepRepoForCycleCheck`'s matching comment
  // for why an eager `val` pair here would recurse infinitely at construction time.
  private[pipelines] lazy val rootRepoForCycleCheck = new PipelineRootRepository(ctx)

  /** HEL-913: resolves the LOWEST-POSITIONED root of `pipelineId` -- the single-root-compatible
   *  anchor every write below that creates or promotes a `parent_step_id IS NULL` row must set
   *  as `root_id`, or V98's CHECK constraint (`(parent_step_id IS NULL) = (root_id IS NOT
   *  NULL)`) aborts the write outright. Every pipeline has at least one root by construction
   *  (task 4.6) -- `.head` is safe here in the same sense `PipelineRepository.create`'s own
   *  invariant makes it safe; a pipeline with zero roots is a bug elsewhere; this queries the
   *  SAME transaction it is composed into, so it always sees a root created earlier in that
   *  transaction (e.g. the single-call transactional pipeline-create path). */
  private[pipelines] def firstRootIdAction(pipelineId: String): DBIO[String] =
    rootsTable.filter(_.pipelineId === pipelineId).sortBy(_.position).map(_.id).result.head

  /** Owner-scoped list. Returns empty vector when the parent pipeline does not
    * exist or is owned by someone else. */
  def listByPipeline(pipelineId: PipelineId, user: AuthenticatedUser): Future[Vector[PipelineStep]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    val query = for {
      step     <- stepsTable if step.pipelineId === pipelineId.value
      pipeline <- pipelinesTable if pipeline.id === step.pipelineId && pipeline.ownerId === ownerUuid
    } yield step
    ctx.withUserContext(user.id.value)(query.result).map(rows => executionOrder(rows.toVector.map(rowToDomain)))
  }

  /** Owner-scoped findById via the parent-pipeline JOIN. */
  def findById(id: PipelineStepId, user: AuthenticatedUser): Future[Option[PipelineStep]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    val query = for {
      step     <- stepsTable if step.id === id.value
      pipeline <- pipelinesTable if pipeline.id === step.pipelineId && pipeline.ownerId === ownerUuid
    } yield step
    ctx.withUserContext(user.id.value)(query.result.headOption).map(_.map(rowToDomain))
  }

  // ── Internal (ACL-bypassing) variants for post-access-check callers ───────
  //
  // These methods drop the owner-JOIN predicate and run under withSystemContext
  // (helio_privileged BYPASSRLS). They are called ONLY after PipelineService has
  // confirmed that the caller holds a sharing grant via findByIdShared. An editor
  // grantee is not the pipeline owner, so the owner-JOIN in the non-internal
  // variants would silently return no rows.
  //
  // Every callsite MUST have a comment explaining why ACL bypass is safe.

  /** ACL-bypassing list. Safe to call only after the caller's pipeline access
    * has been confirmed by PipelineService via findByIdShared.
    *
    * HEL-904 follow-on ruling (2026-08-31): ordering is derived from the
    * `parent_step_id` chain via [[executionOrder]] -- the trunk in order,
    * with each node's tail branches emitted immediately after it -- NOT
    * from a global `position` sort. `position` is a sibling-scoped
    * tiebreaker only (see `reorderInternal`); after the trunk/tail
    * position-renumbering fix, every trunk step's `position` is
    * constantly `0`, so a naive `.sortBy(_.position)` here would leave run
    * order undefined for every multi-step pipeline with more than one
    * trunk step. See design.md's trunk/tail decision. */
  def listByPipelineInternal(pipelineId: PipelineId): Future[Vector[PipelineStep]] =
    ctx.withSystemContext(
      stepsTable.filter(_.pipelineId === pipelineId.value).result
    ).map(rows => executionOrder(rows.toVector.map(rowToDomain)))

  /** The raw rows as domain steps in [[executionOrder]] (HEL-1629: the draft save checks lane cycles on the rows it just wrote). */
  def domainOf(rows: Vector[PipelineStepRow]): Vector[PipelineStep] = executionOrder(rows.map(rowToDomain))

  /** HEL-1206 design.md D6 -- [[listByPipelineInternal]] plus [[rootIdsOf]]'s side-map from ONE
    * query (the row already carries `root_id`), so provenance resolves steps + trunk roots in a
    * single read. Privileged (`withSystemContext`), same basis as both methods it combines. */
  def listWithRootIdsInternal(pipelineId: PipelineId): Future[(Vector[PipelineStep], Map[PipelineStepId, PipelineRootId])] =
    ctx.withSystemContext(listWithRootIdsAction(pipelineId))

  /** [[listWithRootIdsInternal]] as a composable `DBIO` (HEL-1629): the fingerprint read runs it, with the other definition
   *  reads, inside one privileged transaction. */
  def listWithRootIdsAction(pipelineId: PipelineId): DBIO[(Vector[PipelineStep], Map[PipelineStepId, PipelineRootId])] =
    stepsTable.filter(_.pipelineId === pipelineId.value).result.map { rows =>
      val rootIds = rows.collect { case r if r.rootId.isDefined => PipelineStepId(r.id) -> PipelineRootId(r.rootId.get) }.toMap
      (executionOrder(rows.toVector.map(rowToDomain)), rootIds)
    }

  /** HEL-914 (production N+1 fix, HEL-865's field report -- 220,197-char response on a
    * 25-source/43-pipeline workspace): the multi-pipeline sibling of [[listByPipelineInternal]] --
    * one round trip for every id in `pipelineIds` instead of one per id.
    * `WorkspaceContextService.buildPipeline`'s lane-tree computation was calling
    * `listByPipelineInternal` PER PIPELINE inside `assemble`'s `Future.traverse` fan-out, on top
    * of the two per-pipeline root lookups already batched by [[rootIdsOfBatch]] /
    * `PipelineRepository.listRootDataSourceIdsInternalBatch` -- this closes the last of the three.
    * DELIBERATELY NOT reused by `PipelineService.analyze` (a separate, security-adjacent read
    * path with its own single-pipeline steps fetch) -- this method exists ONLY for the lane-tree
    * caller. Privileged (`withSystemContext`), on the SAME basis as `listByPipelineInternal` --
    * it does NOT itself check ownership. The only caller must feed it an id set that is ALREADY
    * owner-scoped (there, `PipelineSummaryResponse.id` values from the owner-scoped
    * `PipelineService.listSummaries` call), never a caller-supplied/unvalidated id set -- see
    * `PipelineRepository.listRootDataSourceIdsInternalBatch`'s matching doc and the HEL-384
    * near-miss it guards against. `executionOrder` is applied PER PIPELINE (grouped before
    * ordering, never across the combined result) -- it walks a `parent_step_id` chain that is
    * only meaningful within a single pipeline's own steps. */
  def listByPipelineInternalBatch(pipelineIds: Set[PipelineId]): Future[Map[PipelineId, Vector[PipelineStep]]] =
    if (pipelineIds.isEmpty) Future.successful(Map.empty)
    else {
      val ids = pipelineIds.map(_.value)
      ctx.withSystemContext(
        stepsTable.filter(_.pipelineId.inSet(ids)).result
      ).map(_.map(rowToDomain).groupBy(_.pipelineId).map { case (pid, rows) =>
        (pid, executionOrder(rows.toVector))
      })
    }

  /** ACL-bypassing step lookup. Safe to call only after pipeline access
    * has been confirmed by PipelineService via findByIdShared. */
  def findByIdInternal(id: PipelineStepId): Future[Option[PipelineStep]] =
    ctx.withSystemContext(
      stepsTable.filter(_.id === id.value).result.headOption
    ).map(_.map(rowToDomain))

  private[pipelines] val MaxDeleteAttempts = 3

  private[pipelines] def rowToDomain(row: PipelineStepRow): PipelineStep = {
    val stepId = PipelineStepId(row.id)
    val pid    = PipelineId(row.pipelineId)
    PipelineStepConfigCodec.decode(row.op, row.config) match {
      case Success(cfg: RenameConfig)    => RenameStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: FilterConfig)    => FilterStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: JoinConfig)      => JoinStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: ComputeConfig)   => ComputeStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: GroupByConfig)   => GroupByStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: CastConfig)      => CastStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: SelectConfig)    => SelectStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: LimitConfig)     => LimitStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: SortConfig)      => SortStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: AggregateConfig) => AggregateStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: SplitTextConfig) => SplitTextStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: ExtractHeadingsConfig) => ExtractHeadingsStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: ChunkByTokenCountConfig) => ChunkByTokenCountStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: DateBucketConfig) => DateBucketStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: PivotConfig) => PivotStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: WindowConfig) => WindowStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: UnpivotConfig) => UnpivotStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: DedupeConfig) => DedupeStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: FillNullConfig) => FillNullStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: StringOpsConfig) => StringOpsStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: UnionConfig) => UnionStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: LookupConfig) => LookupStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: AssertConfig) => AssertStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: UpsertSourceConfig) => UpsertSourceStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: ConvertFormatConfig) => ConvertFormatStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: AnalyzeWithAiConfig) => AnalyzeWithAiStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(cfg: GenerateTextConfig) => GenerateTextStep(stepId, pid, row.position, cfg, row.createdAt, row.updatedAt, parentStepId = row.parentStepId.map(PipelineStepId(_)), enabled = row.enabled)
      case Success(other) =>
        throw new IllegalStateException(
          s"PipelineStepRepository: codec returned unexpected config type ${other.getClass.getName} for op '${row.op}'"
        )
      case Failure(ex) =>
        throw new IllegalStateException(
          s"PipelineStepRepository: failed to decode config for step ${row.id} (op='${row.op}'): ${ex.getMessage}",
          ex
        )
    }
  }

  /** Encode a typed config (handed in from the service layer) to JSON text. */
  private[pipelines] def encodeConfig(kind: String, config: Any): String =
    PipelineStepConfigCodec.encodeConfig(config)
}

object PipelineStepRepository {

  /** What deleting a step does to the tree (HEL-1522): the single rule behind `deleteInternal`, the preview's
    * removal bookkeeping and the patch-set fingerprint. The lowest-`(position, id)` child is promoted into the
    * deleted step's slot (the tie-break on id makes the choice deterministic when HEL-911 permits tied positions);
    * every other child and its whole subtree is removed with the step. */
  final case class StepRemoval(deletedId: String, headChild: Option[String], tailRoots: Vector[String], tailDescendants: Set[String]) {
    /** The deleted step plus the tail subtrees. */
    def removed: Set[String] = tailDescendants + deletedId
  }

  /** Pure. `rows` = every step of the pipeline as `(id, parentStepId, position)`. */
  def removalOf(deletedId: String, rows: Seq[(String, Option[String], Int)]): StepRemoval = {
    val childrenOf = rows.groupBy(_._2).map { case (parent, kids) => parent -> kids.sortBy(k => (k._3, k._1)).map(_._1).toVector }
    def subtree(root: String): Vector[String] = root +: childrenOf.getOrElse(Some(root), Vector.empty).flatMap(subtree)
    val children = childrenOf.getOrElse(Some(deletedId), Vector.empty)
    StepRemoval(deletedId, children.headOption, children.drop(1), children.drop(1).flatMap(subtree).toSet)
  }

  /** HEL-913 task 7.5/7.5a: pure function over raw rows -- every step id belonging to `rootId`,
    * the root-level step itself (`root_id = rootId`) PLUS its entire descendant subtree, walked
    * via `parent_step_id` (NOT just the trunk `childrenOfRoot`/`trunkOfRoot` cover -- a tail
    * branch off a root-level step belongs to that root too). `private[pipelines]` so
    * `PipelineRootRemovalSpec` can prove this directly, mirroring the `PipelineService`
    * companion-object testable-pure-helper convention this ticket has used repeatedly (7.3c-i,
    * `classifyDbError`). */
  private[pipelines] def descendantsOfRoot(rows: Vector[PipelineStepRow], rootId: String): Set[String] = {
    val rootLevelIds = rows.filter(_.rootId.contains(rootId)).map(_.id).toSet
    def expand(frontier: Set[String], acc: Set[String]): Set[String] = {
      val children = rows.filter(r => r.parentStepId.exists(frontier.contains)).map(_.id).toSet
      val newOnes  = children -- acc
      if (newOnes.isEmpty) acc else expand(newOnes, acc ++ newOnes)
    }
    expand(rootLevelIds, rootLevelIds)
  }

  /** Internal row representation — never crosses the public boundary. Use
   *  [[PipelineStep]] outside the repository. */
  case class PipelineStepRow(
      id: String,
      pipelineId: String,
      position: Int,
      op: String,
      config: String,
      enabled: Boolean,
      createdAt: Instant,
      updatedAt: Instant,
      parentStepId: Option[String] = None,
      // HEL-913: DB-column-only for this stage -- V98's CHECK constraint
      // ((parent_step_id IS NULL) = (root_id IS NOT NULL)) requires every
      // parentless row to carry it, so every INSERT/UPDATE below that creates
      // or promotes a parentless row resolves and sets it. NOT yet surfaced
      // on the `PipelineStep` domain trait/case classes (that generalization
      // is entangled with the engine's NodeKey/RootKey contract, a later
      // stage of this ticket) -- reading it back into the domain layer is
      // deferred, but every WRITE path here already keeps it correct so the
      // CHECK constraint is never violated by ordinary application traffic.
      rootId: Option[String] = None
  )

  class PipelineStepTable(tag: Tag) extends Table[PipelineStepRow](tag, "pipeline_steps") {
    def id           = column[String]("id", O.PrimaryKey)
    def pipelineId   = column[String]("pipeline_id")
    def position     = column[Int]("position")
    def op           = column[String]("op")
    def config       = column[String]("config")
    def enabled      = column[Boolean]("enabled")
    def createdAt    = column[Instant]("created_at")
    def updatedAt    = column[Instant]("updated_at")
    def parentStepId = column[Option[String]]("parent_step_id")
    def rootId       = column[Option[String]]("root_id")

    def * = (id, pipelineId, position, op, config, enabled, createdAt, updatedAt, parentStepId, rootId).mapTo[PipelineStepRow]
  }
}

/** HEL-1069: raised by [[PipelineStepRepository.spliceInsertReportingInternal]] when a caller opted in
  * to `rejectIfReparents` and the splice would have re-parented existing steps. Nothing was written. */
final case class ReparentRejected(movedStepIds: Seq[String]) extends Exception(
  s"This insert would re-parent existing step(s): ${movedStepIds.mkString(", ")}. " +
    "Nothing was changed. To add a sibling lane, anchor with parentStepId and attachAsTail=true; " +
    "to insert in the middle of the chain deliberately, omit rejectIfReparents (attachAsTail=false)."
)
