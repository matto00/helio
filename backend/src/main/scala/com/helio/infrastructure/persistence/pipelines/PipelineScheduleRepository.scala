package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.DbContext
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** Owner-scoped (via parent pipeline) Slick repository for
 *  `pipeline_schedules` — a 1:1 child of `pipelines` with no `owner_id`
 *  column of its own (indirect-owner RLS, V62 — mirrors
 *  `PipelineRunRepository`'s JOIN-to-`pipelines.owner_id` shape). */
class PipelineScheduleRepository(
    protected val ctx: DbContext,
    protected val locks: PipelineDefinitionLocks = PipelineDefinitionLocks.Enforced,
    // HEL-2258 (D4): told after a schedule of this pipeline was written or deleted on this backend.
    onChanged: PipelineId => Unit = _ => ()
)(implicit protected val ec: ExecutionContext) extends PipelineScheduleClaimOps with PipelineScheduleWriteOps with PipelineScheduleLiveOps {

  import PipelineScheduleRepository._

  protected val table          = TableQuery[PipelineScheduleTable]
  protected val pipelinesTable = TableQuery[PipelineRepository.PipelineTable]

  protected def rowToDomain(row: PipelineScheduleRow): PipelineSchedule =
    PipelineSchedule(
      id         = PipelineScheduleId(row.id),
      pipelineId = PipelineId(row.pipelineId),
      kind       = ScheduleKind.fromString(row.kind)
        .getOrElse(throw new IllegalStateException(s"Unknown schedule kind in DB: '${row.kind}'")),
      expression = row.expression,
      enabled    = row.enabled,
      timezone   = row.timezone,
      nextRunAt  = row.nextRunAt,
      lastRunAt  = row.lastRunAt,
      createdAt  = row.createdAt,
      updatedAt  = row.updatedAt,
      slowedFrom   = row.slowedFrom,
      slowedReason = row.slowedReason
    )

  /** Owner-scoped read via JOIN to the parent pipeline's `owner_id` — the
   *  same indirect-ACL shape as `PipelineRunRepository.listByPipeline`.
   *  Returns `None` both when no schedule exists and when the caller does
   *  not own the pipeline (existence not leaked at this layer — the service
   *  layer's `pipelineRepo.findByIdOwned` check is what actually
   *  distinguishes "pipeline not found" from "no schedule yet"). */
  def findByPipelineId(pipelineId: PipelineId, user: AuthenticatedUser): Future[Option[PipelineSchedule]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    val query = for {
      schedule <- table if schedule.pipelineId === pipelineId.value
      pipeline <- pipelinesTable if pipeline.id === schedule.pipelineId && pipeline.ownerId === ownerUuid
    } yield schedule
    ctx.withUserContext(user.id.value)(query.result.headOption).map(_.map(rowToDomain))
  }

  /** HEL-1837: ACL-bypassing read of one pipeline's schedule, for a caller that has JUST authorized that same pipeline id
   *  with `PipelineRepository.findByIdShared` (owner, or an editor/viewer grantee). Needed because [[findByPipelineId]]
   *  joins on `pipeline.ownerId === user`, which returns nothing for a grantee. System context (BYPASSRLS) is correct
   *  here only because the service checks access first; never call this from a request path without that check. */
  def findByPipelineIdInternal(pipelineId: PipelineId): Future[Option[PipelineSchedule]] =
    ctx.withSystemContext(table.filter(_.pipelineId === pipelineId.value).result.headOption).map(_.map(rowToDomain))

  /** HEL-1574: every enabled schedule on a pipeline the caller owns, plus the sources feeding them, in exactly two
   *  queries regardless of pipeline/source counts. `sources` carries one row per distinct source: the soonest
   *  non-null `next_run_at` among its scheduled pipelines (nulls last, ties by pipeline name). Data sources are read
   *  under the caller's RLS context, so only sources the caller can access appear. */
  def listEnabledWithSources(user: AuthenticatedUser): Future[PipelineScheduleList] = {
    val owner = user.id.value
    val itemsQuery =
      sql"""SELECT s.pipeline_id, p.name, s.kind, s.expression, s.timezone, s.next_run_at, s.last_run_at
            FROM pipeline_schedules s JOIN pipelines p ON p.id = s.pipeline_id
            WHERE p.owner_id = $owner::uuid AND s.enabled
            ORDER BY s.next_run_at ASC NULLS LAST, p.name""".as[(String, String, String, String, String, Option[Timestamp], Option[Timestamp])]
    val sourcesQuery =
      sql"""SELECT DISTINCT ON (ds.id) ds.id, ds.name, s.next_run_at, p.id, p.name
            FROM pipeline_roots r
            JOIN pipeline_schedules s ON s.pipeline_id = r.pipeline_id AND s.enabled
            JOIN pipelines p ON p.id = r.pipeline_id AND p.owner_id = $owner::uuid
            JOIN data_sources ds ON ds.id = r.data_source_id
            ORDER BY ds.id, s.next_run_at ASC NULLS LAST, p.name""".as[(String, String, Option[Timestamp], String, String)]
    ctx.withUserContext(user.id.value)(itemsQuery.zip(sourcesQuery)).map { case (items, sources) =>
      val sortedSources = sources
        .map { case (id, name, next, pid, pname) => ScheduledSourceItem(id, name, next.map(_.toInstant), pid, pname) }
        .sortBy(src => (src.nextRunAt.isEmpty, src.nextRunAt.map(_.toEpochMilli).getOrElse(0L), src.sourceName))
      PipelineScheduleList(
        items.map { case (pid, name, kind, expr, tz, next, last) =>
          ScheduledPipelineItem(pid, name, kind, expr, tz, next.map(_.toInstant), last.map(_.toInstant))
        },
        sortedSources
      )
    }
  }

  /** HEL-2096: the enabled schedules of exactly `ids`, with each pipeline's name, in ONE system-context statement (the
   *  V62 schedule policy is owner-only, so a grantee's own context cannot read them: same reason as
   *  [[findByPipelineIdInternal]]). Only for ids the caller has JUST been shown to hold a named grant on, from
   *  `PipelineRepository.visibleRoles` in the same request; an empty set reads nothing. Never call it with ids that did
   *  not come from that access decision. */
  def listEnabledForPipelinesInternal(ids: Set[String]): Future[Vector[ScheduledPipelineItem]] =
    if (ids.isEmpty) Future.successful(Vector.empty)
    else {
      val query =
        for {
          s <- table if s.enabled && s.pipelineId.inSet(ids)
          p <- pipelinesTable if p.id === s.pipelineId
        } yield (s.pipelineId, p.name, s.kind, s.expression, s.timezone, s.nextRunAt, s.lastRunAt)
      ctx.withSystemContext(query.result).map(_.map { case (pid, name, kind, expr, tz, next, last) =>
        ScheduledPipelineItem(pid, name, kind, expr, tz, next, last)
      }.toVector)
    }

  /** Told after a schedule of the pipeline was written, deleted, slowed or woken on this backend. */
  protected def changed(pipelineId: PipelineId): Unit = onChanged(pipelineId)

  /** Owner-scoped delete keyed by `pipeline_id`. Returns `false` (no-op)
   *  both when no schedule exists and when the caller does not own the
   *  pipeline (RLS excludes non-owned rows from the DELETE's row set). */
  def delete(pipelineId: PipelineId, user: AuthenticatedUser): Future[Boolean] =
    ctx.withUserContext(user.id.value)(
      locks.lockPipelines(LockSite.ScheduleDelete, Seq(pipelineId.value)) andThen table.filter(_.pipelineId === pipelineId.value).delete
    ).map { n =>
      if (n > 0) onChanged(pipelineId)
      n > 0
    }

  /** ACL-bypassing bookkeeping update: the tick's bare recompute of a never-computed `next_run_at` (a fired occurrence
   *  is recorded by the claim, [[claimDue]]). System context: same privileged background-job callsite as
   *  [[listTickCandidatesInternal]]. */
  def updateAfterTickInternal(id: PipelineScheduleId, nextRunAt: Option[Instant], lastRunAt: Option[Instant]): Future[Unit] =
    ctx.withSystemContext(
      table.filter(_.id === id.value).map(s => (s.nextRunAt, s.lastRunAt)).update((nextRunAt, lastRunAt))
    ).map(_ => ())
}

object PipelineScheduleRepository {

  case class PipelineScheduleRow(
      id: String,
      pipelineId: String,
      kind: String,
      expression: String,
      enabled: Boolean,
      timezone: String,
      nextRunAt: Option[Instant],
      lastRunAt: Option[Instant],
      createdAt: Instant,
      updatedAt: Instant,
      slowedFrom: Option[String] = None,
      slowedReason: Option[String] = None
  )

  class PipelineScheduleTable(tag: Tag) extends Table[PipelineScheduleRow](tag, "pipeline_schedules") {
    def id         = column[String]("id", O.PrimaryKey)
    def pipelineId = column[String]("pipeline_id")
    def kind       = column[String]("kind")
    def expression = column[String]("expression")
    def enabled    = column[Boolean]("enabled")
    def timezone   = column[String]("timezone")
    def nextRunAt  = column[Option[Instant]]("next_run_at")
    def lastRunAt  = column[Option[Instant]]("last_run_at")
    def createdAt  = column[Instant]("created_at")
    def updatedAt  = column[Instant]("updated_at")
    /** HEL-2258: a generated column (V179). Kept out of `*` so no insert or update writes it. */
    def isLive     = column[Boolean]("is_live")

    def slowedFrom   = column[Option[String]]("slowed_from")
    def slowedReason = column[Option[String]]("slowed_reason")

    def * = (id, pipelineId, kind, expression, enabled, timezone, nextRunAt, lastRunAt, createdAt, updatedAt, slowedFrom, slowedReason)
      .mapTo[PipelineScheduleRow]
  }
}
