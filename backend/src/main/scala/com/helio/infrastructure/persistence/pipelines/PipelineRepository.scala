package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

class PipelineRepository(
    private[pipelines] val ctx: DbContext,
    private[pipelines] val dataSourceRepo: DataSourceRepository
)(implicit private[pipelines] val ec: ExecutionContext)
    extends PipelineLookupOps with PipelineWriteOps with PipelineLastRunOps with PipelineDriftOps with PipelineLiveFactsOps {

  import PipelineRepository._

  private[pipelines] val pipelinesTable   = TableQuery[PipelineTable]
  private val dataSourcesTable = TableQuery[DataSourceRepository.DataSourceTable]
  private[pipelines] val permTable        = TableQuery[ResourcePermissionRepository.ResourcePermissionTable]
  private[pipelines] val rootsTable       = TableQuery[PipelineRootRepository.PipelineRootTable]

  // HEL-913: constructed internally (not injected) so the 50+ existing call sites of
  // `new PipelineRepository(ctx, dataSourceRepo)` across the codebase are unaffected --
  // `PipelineRootRepository` has no dependency beyond `ctx`, so there is nothing a caller could
  // meaningfully override by injecting its own instance here.
  private[pipelines] val rootRepo = new PipelineRootRepository(ctx)

  // HEL-1101 task 3.1/3.2 (design.md Decision 4): needed only for its `findUpsertWriteEdges`
  // query (`PipelineCycleGuard`'s graph read) -- same "no injected dependency needed" reasoning
  // as `rootRepo` above, since this repo requires nothing beyond `ctx`.
  private[pipelines] val stepRepoForCycleCheck = new PipelineStepRepository(ctx)

  private[pipelines] def rowToPipeline(row: PipelineRow): Pipeline =
    Pipeline(
      id            = PipelineId(row.id),
      name          = row.name,
      lastRunStatus = row.lastRunStatus,
      lastRunAt     = row.lastRunAt,
      createdAt     = row.createdAt,
      updatedAt     = row.updatedAt,
      ownerId       = UserId(row.ownerId.toString),
      tag           = row.tag
    )

  /** HEL-913: `PipelineSummary`'s `sourceDataSourceId`/`sourceDataSourceName` fields are
    * preserved as-is at this task (the wire shape moves to `roots[]` in task 7.2, a later
    * stage) -- populated here from the pipeline's LOWEST-POSITIONED root (`pipeline_roots`,
    * `position = 0`) rather than the now-dropped `pipelines.source_data_source_id` column. This
    * keeps every existing consumer of `PipelineSummary` correct for the single-root case
    * (today's only case) while the underlying storage has already moved to `pipeline_roots`. */
  private def summaryQuery(filteredPipelines: Query[PipelineTable, PipelineRow, Seq]) =
    for {
      pipeline   <- filteredPipelines
      root       <- rootsTable if root.pipelineId === pipeline.id && root.position === 0
      dataSource <- dataSourcesTable if dataSource.id === root.dataSourceId
      // HEL-873 (design.md Decision 3): `lastRunTruncated` is deliberately kept OFF `PipelineRow`/
      // `*` (mirrors `lastSourceSchema`'s table-local-only convention) so the 9-arity `*` mapper
      // and every `PipelineRow(...)` construction site (`create`/`createAction`) stay unchanged --
      // it is read here, targeted, and written via the equally targeted `updateLastRun` projection.
    } yield (pipeline, root.dataSourceId, dataSource.name, pipeline.lastRunTruncated, pipeline.lastRunStepRowCounts)

  /** HEL-913 task 7.2: every root (position-ordered) for the given pipeline ids, each joined to
    * its `DataSource` name -- the multi-root sibling of `summaryQuery`'s position-0-only join.
    * Privileged (`withSystemContext`): every caller here has already resolved ACL for the
    * pipelines themselves via `summaryQuery`'s own owner/sharing filter; a root can never be
    * read for a pipeline the caller couldn't already see. */
  private def allRootsQuery(pipelineIds: Set[String]) =
    (for {
      root       <- rootsTable if root.pipelineId.inSet(pipelineIds)
      dataSource <- dataSourcesTable if dataSource.id === root.dataSourceId
    } yield (root.pipelineId, root.id, root.position, root.dataSourceId, dataSource.name))
      .sortBy { case (pid, _, pos, _, _) => (pid, pos) }

  private def rootsByPipelineId(pipelineIds: Set[String]): DBIO[Map[String, Vector[PipelineRootSummary]]] =
    allRootsQuery(pipelineIds).result.map(_.groupBy(_._1).view.mapValues(_.map { case (_, rid, _, dsId, dsName) =>
      PipelineRootSummary(rid, dsId, dsName)
    }.toVector).toMap)

  /** HEL-1734: the roots of one pipeline in position order, each with its source's name, as a composable `DBIO` (the draft
   *  save returns them from the transaction that wrote them). Same join as the summary's. */
  def rootsAction(id: PipelineId): DBIO[Vector[PipelineRootSummary]] =
    rootsByPipelineId(Set(id.value)).map(_.getOrElse(id.value, Vector.empty))

  private def rowToSummary(p: PipelineRow, sourceDataSourceId: String, srcName: String, roots: Vector[PipelineRootSummary], lastRunTruncated: Option[Boolean], lastRunStepRowCounts: Option[String]): PipelineSummary =
    PipelineSummary(
      id                   = p.id,
      name                 = p.name,
      sourceDataSourceId   = sourceDataSourceId,
      sourceDataSourceName = srcName,
      roots                = roots,
      lastRunStatus        = p.lastRunStatus,
      lastRunAt            = p.lastRunAt.map(_.toString),
      lastRunRowCount      = p.lastRunRowCount,
      lastRunTruncated     = lastRunTruncated,
      lastRunStepRowCounts = lastRunStepRowCounts,
      ownerId              = p.ownerId.toString,
      tag                  = p.tag,
      createdAt            = p.createdAt.toString,
      updatedAt            = p.updatedAt.toString
    )

  /** Sharing-aware joined summary. Returns Some for owner or grantee callers. */
  def findSummaryByIdShared(id: PipelineId, callerOpt: Option[AuthenticatedUser]): Future[Option[PipelineSummary]] =
    findByIdShared(id, callerOpt).flatMap {
      case None => Future.successful(None)
      case Some(_) =>
        ctx.withSystemContext {
          for {
            headOpt <- summaryQuery(pipelinesTable.filter(_.id === id.value)).result.headOption
            roots   <- rootsByPipelineId(Set(id.value))
          } yield headOpt.map { case (p, srcId, srcName, truncated, stepCounts) => rowToSummary(p, srcId, srcName, roots.getOrElse(id.value, Vector.empty), truncated, stepCounts) }
        }
    }

  /** The name, tag and roots the fingerprint hashes, as a composable `DBIO` (HEL-1629): the same join `findSummaryByIdShared`
   *  runs, but ACL-free because the fingerprint read has already authorized the caller, and re-read INSIDE the fingerprint's
   *  own transaction so a rename after an earlier summary read is reflected. */
  def findDefinitionHeadAction(id: PipelineId): DBIO[Option[PipelineSummary]] =
    for {
      headOpt <- summaryQuery(pipelinesTable.filter(_.id === id.value)).result.headOption
      roots   <- rootsByPipelineId(Set(id.value))
    } yield headOpt.map { case (p, srcId, srcName, truncated, stepCounts) => rowToSummary(p, srcId, srcName, roots.getOrElse(id.value, Vector.empty), truncated, stepCounts) }

  /** Runs `action` in one privileged transaction (HEL-1629): every call site of the fingerprint read, which covers other
   *  users' panels and alert rules and so must not run under RLS (a user-context run would hide rows, never match the save's
   *  hash, and make the save answer 409 forever). */
  def runPrivileged[R](action: DBIO[R]): Future[R] = ctx.withSystemContext(action)

  /** [[runPrivileged]] on ONE read-only REPEATABLE READ snapshot, for the reads a client bases a draft on: separate
   *  READ COMMITTED statements could straddle a writer's commit (content ABA, X to Y to X). `SET TRANSACTION` is legal
   *  only as the transaction's first statement, which is why it is composed in front of `action` here. */
  def runPrivilegedSnapshot[R](action: DBIO[R]): Future[R] =
    ctx.withSystemContext(sqlu"SET TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY".andThen(action))

  /** Owner-scoped joined summary for a single pipeline. */
  def findSummaryById(id: PipelineId, user: AuthenticatedUser): Future[Option[PipelineSummary]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value) {
      for {
        headOpt <- summaryQuery(pipelinesTable.filter(p => p.id === id.value && p.ownerId === ownerUuid)).result.headOption
        roots   <- rootsByPipelineId(Set(id.value))
      } yield headOpt.map { case (p, srcId, srcName, truncated, stepCounts) => rowToSummary(p, srcId, srcName, roots.getOrElse(id.value, Vector.empty), truncated, stepCounts) }
    }
  }

  /** Owner-scoped list summaries — only returns pipelines owned by the
    * caller. Replaces the unscoped pre-CS2 listing that leaked every
    * pipeline to every authenticated user. `tag`, when given, exact-matches
    * (HEL-366 tasks.md 2.5) — `None` is the pre-existing unfiltered behavior. */
  def listSummaries(user: AuthenticatedUser, tag: Option[String] = None): Future[Vector[PipelineSummary]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    val query = tag match {
      case Some(t) => summaryQuery(pipelinesTable.filter(p => p.ownerId === ownerUuid && p.tag === t))
      case None    => summaryQuery(pipelinesTable.filter(_.ownerId === ownerUuid))
    }

    ctx.withUserContext(user.id.value) {
      for {
        rows  <- query.result
        roots <- rootsByPipelineId(rows.map(_._1.id).toSet)
      } yield rows
        // HEL-1022: most-recently-edited first, matching DashboardRepository/AuditEventRepository's
        // existing default-ordering convention. Sorted on the `Instant` (not the `String` rendering
        // `rowToSummary` produces below) -- `Instant.toString` drops trailing zero fractional
        // digits, which breaks lexical ordering between e.g. a whole-second and a sub-second
        // timestamp.
        .sortBy { case (p, _, _, _, _) => p.updatedAt }(Ordering[Instant].reverse)
        .map { case (p, srcId, srcName, truncated, stepCounts) => rowToSummary(p, srcId, srcName, roots.getOrElse(p.id, Vector.empty), truncated, stepCounts) }
        .toVector
    }
  }

  /** HEL-2077: the caller's pipelines plus every pipeline on which they hold a NAMED `viewer`/`editor` grant, each with the
    * caller's list role (`owner` whenever they own it). A sibling of `listSummaries`, which stays owner-only for its
    * server callers.
    *
    * Two reads, each on its own pool. Step 1 is the access decision and runs in the caller's user context, so
    * `pipelines_select` applies on the app pool: ONE left join on the caller's own grant row (never a union, so a
    * pipeline is listed once even when its owner holds a grant row on it), kept where `owner_id = caller OR grant`.
    * That explicit predicate is the only guard on a BYPASSRLS pool and a second guard beside the policy elsewhere.
    * Step 2 loads the summaries (roots and their source names, which a grantee's own context cannot read through
    * `data_sources_owner`) on the system pool for EXACTLY the ids step 1 returned, as `findSummaryByIdShared` does for one
    * id. It can never widen the set. */
  def listVisibleSummaries(user: AuthenticatedUser, tag: Option[String] = None): Future[Vector[(PipelineSummary, String)]] =
    for {
      roleById <- visibleRoles(user, tag)
      summaries <-
        if (roleById.isEmpty) Future.successful(Vector.empty[(PipelineSummary, String)])
        else ctx.withSystemContext(
          for {
            rows  <- summaryQuery(pipelinesTable.filter(p => p.id.inSet(roleById.keySet))).result
            roots <- rootsByPipelineId(roleById.keySet)
          } yield rows
            .sortBy { case (p, _, _, _, _) => p.updatedAt }(Ordering[Instant].reverse)
            .map { case (p, srcId, srcName, truncated, stepCounts) =>
              (rowToSummary(p, srcId, srcName, roots.getOrElse(p.id, Vector.empty), truncated, stepCounts), roleById(p.id))
            }
            .toVector
        )
    } yield summaries

  /** HEL-2077 step 1, extracted for HEL-2096 (behaviour-preserving): the access decision. Pipeline id -> the caller's list
    * role (`owner`, `editor` or `viewer`) for every pipeline the caller owns or holds a NAMED grant on, in ONE statement
    * on the caller's user context (the app pool, so `pipelines_select` applies). The explicit
    * `owner_id = caller OR grant present` predicate is the only guard on a BYPASSRLS pool. */
  def visibleRoles(user: AuthenticatedUser, tag: Option[String] = None): Future[Map[String, String]] = {
    val uid = UUID.fromString(user.id.value)
    val tagged = tag match {
      case Some(t) => pipelinesTable.filter(_.tag === t)
      case None    => pipelinesTable
    }
    val candidates = tagged
      .joinLeft(permTable.filter(g => g.resourceType === "pipeline" && g.granteeId === uid && g.role.inSet(GrantRoles)))
      .on((p, g) => p.id === g.resourceId)
      .filter { case (p, g) => p.ownerId === uid || g.map(_.role).isDefined }
      .map { case (p, g) => (p.id, p.ownerId, g.map(_.role)) }
    ctx.withUserContext(user.id.value)(candidates.result)
      .map(_.map { case (id, ownerId, role) => id -> listRole(ownerId == uid, role) }.toMap)
  }
}

object PipelineRepository {

  /** HEL-2077: the roles a pipeline LIST item carries. A named grant is `viewer` or `editor` (V16 allows nothing else). */
  val ListRoleOwner: String = "owner"
  private val GrantRoles: Set[String] = Set("editor", "viewer")
  private def listRole(isOwner: Boolean, grantRole: Option[String]): String =
    if (isOwner) ListRoleOwner else grantRole.getOrElse("viewer")

  implicit val instantColumnType: BaseColumnType[Instant] =
    MappedColumnType.base[Instant, Timestamp](
      instant => Timestamp.from(instant),
      ts      => ts.toInstant
    )

  /** One root as it appears on a `PipelineSummary` (HEL-913 task 7.2) -- `position`-ordered by
    * the caller that assembles the `Vector`, never re-sorted downstream. */
  case class PipelineRootSummary(
      id: String,
      dataSourceId: String,
      dataSourceName: String
  )

  /** Flat DTO returned by the list-summaries query. `sourceDataSourceId`/`sourceDataSourceName`
    * (the lowest-positioned root's convenience fields, unchanged since Stage 1) are KEPT
    * alongside the new `roots` (additive, HEL-913 task 7.2) -- removing them would cascade into
    * `PipelineRunService`/`WorkspaceContextService`/`PatchSetPreviewProjection`/
    * `PatchSetApplyResolvers`/`RefinementEditShape`/`PipelineProposalService`/
    * `WorkspaceSearchService` (12 files, ~59 call sites total across the codebase), none of
    * which is this task's own scope -- tracked as remaining work, not silently dropped (see
    * files-modified.md). */
  case class PipelineSummary(
      id: String,
      name: String,
      sourceDataSourceId: String,
      sourceDataSourceName: String,
      roots: Vector[PipelineRootSummary],
      lastRunStatus: Option[String],
      lastRunAt: Option[String],
      lastRunRowCount: Option[Long],
      // HEL-873 (design.md Decision 3): NULL/None is "not recorded" -- see `pipelines
      // .last_run_truncated`'s own doc on `PipelineTable` below.
      lastRunTruncated: Option[Boolean] = None,
      // HEL-1579 (V135): the latest run's per-step row counts as compact JSON text (step id -> count); None = not
      // recorded. Parsed to an object at the protocol boundary.
      lastRunStepRowCounts: Option[String] = None,
      ownerId: String = "",
      tag: Option[String] = None,
      // HEL-1022: the list-summaries default sort is "most recently edited first" -- `lastRunAt`
      // means "last run", not "last edited", and is `None` for a never-run pipeline. `createdAt`/
      // `updatedAt` were already columns on `pipelines`/`PipelineRow`; this projects them onto
      // the DTO for the first time so the UI can sort/default on the field it actually means.
      createdAt: String = "",
      updatedAt: String = ""
  )

  case class PipelineRow(
      id: String,
      name: String,
      lastRunStatus: Option[String],
      lastRunAt: Option[Instant],
      createdAt: Instant,
      updatedAt: Instant,
      lastRunRowCount: Option[Long],
      ownerId: UUID,
      tag: Option[String] = None
  )

  // Constructor param renamed `slickTag` (not `tag`) — this table declares
  // its own `tag` *column* (HEL-366), which would otherwise shadow Slick's
  // own `Tag` constructor parameter of the same name.
  class PipelineTable(slickTag: Tag) extends Table[PipelineRow](slickTag, "pipelines") {
    def id                 = column[String]("id", O.PrimaryKey)
    def name               = column[String]("name")
    def lastRunStatus      = column[Option[String]]("last_run_status")
    def lastRunAt          = column[Option[Instant]]("last_run_at")
    def createdAt          = column[Instant]("created_at")
    def updatedAt          = column[Instant]("updated_at")
    def lastRunRowCount    = column[Option[Long]]("last_run_row_count")
    def ownerId            = column[UUID]("owner_id")
    def tag                = column[Option[String]]("tag")

    // HEL-462: schema-drift baseline. Table-local only — deliberately absent
    // from `*` / `PipelineRow` / the `Pipeline` domain model (design D2), so
    // every existing read path and the 22-arity projection stay untouched.
    // Read/written exclusively via the targeted `findLastSourceSchema` /
    // `updateLastSourceSchema` projections above.
    def lastSourceSchema   = column[Option[String]]("last_source_schema")

    // HEL-873 (design.md Decision 3): denormalised alongside `lastRunRowCount`, written in the
    // SAME `updateLastRun`/`updateLastRunInternal` statement so the pair can never be written
    // apart. Kept off `*`/`PipelineRow`, mirroring `lastSourceSchema` above -- read only via the
    // targeted `summaryQuery` projection (`PipelineSummary.lastRunTruncated`).
    def lastRunTruncated   = column[Option[Boolean]]("last_run_truncated")

    // HEL-1579 (V135): the latest run's per-step row counts, written in the SAME statement as
    // `lastRunRowCount`; off `*`/`PipelineRow` like `lastRunTruncated`, read via `summaryQuery`.
    def lastRunStepRowCounts = column[Option[String]]("last_run_step_row_counts")

    def * =
      (id, name, lastRunStatus, lastRunAt, createdAt, updatedAt, lastRunRowCount, ownerId, tag)
        .mapTo[PipelineRow]
  }
}
