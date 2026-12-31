package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.DbContext
import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineRunId, UserId}
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** Persistence layer for `pipeline_runs`.
 *
 *  HEL-1492: an editor grantee's run is persisted too, through [[insertGranteeRunIfUnderOwnerCap]] /
 *  [[insertGranteeDryRun]] (re-authorized in-transaction) and the `*Internal` lifecycle writes.
 *
 *  HEL-265 CS2: all reads and writes are gated by the parent pipeline's
 *  `owner_id`. Runs inherit ACL from their parent pipeline (no separate
 *  `owner_id` column). Writes that the caller cannot prove ownership of
 *  become silent no-ops — keeps the run-lifecycle path resilient to a
 *  pipeline being deleted mid-run.
 *
 *  [[insertRunInternal]] / [[insertDryRunInternal]] /
 *  [[updateRunTerminalInternal]] / [[deleteOldRunsInternal]] /
 *  [[deleteOldDryRunsInternal]] bypass the ACL, for a caller that has
 *  already authorized the run. */
class PipelineRunRepository(private[pipelines] val ctx: DbContext)(implicit private[pipelines] val ec: ExecutionContext)
    extends PipelineRunInsertOps with PipelineRunCapOps with PipelineRunLiveOps with PipelineRunLifecycleOps with PipelineRunReadOps {

  import PipelineRunRepository._

  private[pipelines] val runsTable       = TableQuery[PipelineRunTable]
  private[pipelines] val pipelinesTable  = TableQuery[PipelineRepository.PipelineTable]
  private[pipelines] val assertionsTable = TableQuery[PipelineRunAssertionTable]
  private[pipelines] val permTable       = TableQuery[ResourcePermissionRepository.ResourcePermissionTable]

  /** Owner-scoped dry-run insert. Silent no-op when the caller does not own
    * the parent pipeline. Dry runs are always triggered interactively (the
    * scheduler never dry-runs), so `triggerSource` is always `"manual"` --
    * no caller-supplied parameter. `truncatedReadsJson` (HEL-873, design.md
    * Decision 2a): a dry run inserts an already-terminal row in one
    * statement, so it must never leave this NULL, unlike `insertRunInternal`'s
    * queued row. */
  def insertDryRun(runId: PipelineRunId, pipelineId: PipelineId, startedAt: Instant, rowCount: Int, user: AuthenticatedUser, truncatedReadsJson: String, triggeredByUserId: Option[String] = None): Future[Unit] =
    ctx.withUserContext(user.id.value)(pipelineOwnedAction(pipelineId, user)).flatMap {
      case false => Future.successful(())
      case true  => insertDryRunInternal(runId, pipelineId, startedAt, rowCount, truncatedReadsJson, triggeredByUserId)
    }

  /** HEL-1492: an EDITOR grantee's dry-run insert -- the privileged counterpart of [[insertDryRun]]. A dry run has
    * no preceding authorized row to key on, so the owner-or-editor predicate is evaluated in the SAME transaction
    * as the insert; a submitter who is neither (grant revoked mid-run, pipeline deleted) writes nothing, silently,
    * like [[insertDryRun]]'s non-owner no-op. */
  def insertGranteeDryRun(runId: PipelineRunId, pipelineId: PipelineId, startedAt: Instant, rowCount: Int, submitter: AuthenticatedUser, truncatedReadsJson: String, triggeredByUserId: Option[String]): Future[Unit] = {
    val action: DBIO[Unit] =
      pipelinesTable.filter(_.id === pipelineId.value).map(_.ownerId).result.headOption.flatMap {
        case None => DBIO.successful(())
        case Some(ownerUuid) =>
          submitterMayRunAction(pipelineId, ownerUuid, submitter).flatMap {
            case false => DBIO.successful(())
            case true  => dryRunRowAction(runId, pipelineId, startedAt, rowCount, truncatedReadsJson, triggeredByUserId)
          }
      }
    // withSystemContext: the editor is not the pipeline owner, so V35 pipeline_runs_owner RLS would refuse this
    // INSERT; bypass is correct because the same transaction re-verifies owner-or-editor (HEL-1492 Q5).
    ctx.withSystemContext(action)
  }

  /** ACL-bypassing dry-run insert, for a caller that has already authorized the run. */
  def insertDryRunInternal(runId: PipelineRunId, pipelineId: PipelineId, startedAt: Instant, rowCount: Int, truncatedReadsJson: String, triggeredByUserId: Option[String] = None): Future[Unit] =
    ctx.withSystemContext(dryRunRowAction(runId, pipelineId, startedAt, rowCount, truncatedReadsJson, triggeredByUserId))

  private def dryRunRowAction(runId: PipelineRunId, pipelineId: PipelineId, startedAt: Instant, rowCount: Int, truncatedReadsJson: String, triggeredByUserId: Option[String]): DBIO[Unit] = {
    val row = PipelineRunRow(
      id             = runId.value,
      pipelineId     = pipelineId.value,
      status         = "dry_run",
      startedAt      = startedAt,
      completedAt    = Some(startedAt),
      rowCount       = Some(rowCount),
      errorLog       = None,
      triggerSource  = "manual",
      truncatedReads = Some(truncatedReadsJson),
      triggeredByUserId = triggeredByUserId.map(UUID.fromString)
    )
    (runsTable += row).map(_ => ())
  }

  /**
   * Owner-scoped retention pass. Silent no-op when the caller does not own
   * the parent pipeline.
   */
  def deleteOldRuns(pipelineId: PipelineId, user: AuthenticatedUser, keepN: Int = 10): Future[Unit] =
    ctx.withUserContext(user.id.value)(pipelineOwnedAction(pipelineId, user)).flatMap {
      case false => Future.successful(())
      case true  => deleteOldRunsInternal(pipelineId, keepN)
    }

  /** ACL-bypassing retention pass, for a caller that has already authorized the run.
    *
    *  HEL-1578 (owner answer `keep-24h`): keeps the `keepN` newest real runs UNION every real run started
    *  within the last [[RetentionWindowHours]] hours, then caps the survivors at the [[RetentionMaxRuns]]
    *  newest. Dry runs are never touched here, and neither are live runs (HEL-2258: [[deleteOldLiveRunsInternal]]):
    *  they are neither ranked nor deleted, so they cannot push another run out. */
  def deleteOldRunsInternal(pipelineId: PipelineId, keepN: Int = 10): Future[Unit] = {
    val pid         = pipelineId.value
    val windowStart = Instant.now().minusSeconds(RetentionWindowHours * 3600L)
    val ranked      = runsTable.filter(r => r.pipelineId === pid && r.status =!= "dry_run" && r.triggerSource =!= LiveTriggerSource)
    val newestN     = ranked.sortBy(r => (r.startedAt.desc, r.id.desc)).take(keepN).map(_.id)
    val inWindow    = ranked.filter(_.startedAt >= windowStart).map(_.id)
    // The cap: only the RetentionMaxRuns newest runs may survive, whatever the union says.
    val capped      = ranked.sortBy(r => (r.startedAt.desc, r.id.desc)).take(RetentionMaxRuns).map(_.id)

    val action = ranked
      .filter(r =>
        (!(r.id.in(newestN) || r.id.in(inWindow)) || !r.id.in(capped)) &&
          // HEL-1541 (design.md D8): ranking is unchanged (an open run still counts), but an in-flight run is never deleted.
          r.completedAt.isDefined
      )
      .delete

    ctx.withSystemContext(action).map(_ => ())
  }

  /**
   * Owner-scoped dry-run retention. Silent no-op when the caller does not
   * own the parent pipeline.
   */
  def deleteOldDryRuns(pipelineId: PipelineId, user: AuthenticatedUser, keepN: Int = 10): Future[Unit] =
    ctx.withUserContext(user.id.value)(pipelineOwnedAction(pipelineId, user)).flatMap {
      case false => Future.successful(())
      case true  => deleteOldDryRunsInternal(pipelineId, keepN)
    }

  /** ACL-bypassing dry-run retention, for a caller that has already authorized the run. */
  def deleteOldDryRunsInternal(pipelineId: PipelineId, keepN: Int = 10): Future[Unit] = {
    val pid = pipelineId.value
    val keepIds = runsTable
      .filter(r => r.pipelineId === pid && r.status === "dry_run")
      .sortBy(r => (r.startedAt.desc, r.id.desc))
      .take(keepN)
      .map(_.id)

    val action = runsTable
      .filter(r => r.pipelineId === pid && r.status === "dry_run" && !r.id.in(keepIds))
      .delete

    ctx.withSystemContext(action).map(_ => ())
  }

  // HEL-904 task 2.10: `findLatestRunIdByOutputDataTypeIdInternal` removed
  // outright -- it resolved a pipeline via `pipelines.output_data_type_id`
  // (dropped, V94) and its only caller (`assertionStatusForDataType`/
  // `DataTypeRoutes`) was already deleted in task 4.1; zero production
  // callers remained, only test callers exercising a method with no live
  // caller (see execution-progress.md cycle 26).
}

object PipelineRunRepository {

  /** HEL-1578: real runs started inside this window survive retention (owner answer `keep-24h`). */
  val RetentionWindowHours: Long = 24L
  /** HEL-1578: hard cap on kept real runs per pipeline, bounding a very busy pipeline. */
  val RetentionMaxRuns: Int = 300
  /** HEL-2258 (D11): live runs kept per pipeline, apart from the others. */
  val LiveRunsKept: Int = 50
  val LiveFailedRunsKept: Int = 10
  /** The stored `trigger_source` of a live run (`services.pipelines.TriggerSource.Live`). */
  val LiveTriggerSource: String = "live"

  /** HEL-1541: the class id (first `int4`) of the run-scoped advisory key `pg_advisory_xact_lock_shared(class, hashtext(runId))`
    * the write-back transaction holds and the reaper try-locks. A dedicated value so the key space is apart from every
    * single-`bigint` advisory key (the cycle lock, the `pipeline-run-concurrency` hashes). */
  val RunOpenClassId: Int = 1380013617 // 0x52554E31, "RUN1"

  /** HEL-1518: where a run stands. `Missing` = no row (deleted with its pipeline, or pruned). */
  sealed trait RunState
  object RunState {
    case object Open     extends RunState
    case object Terminal extends RunState
    case object Missing  extends RunState
  }

  /** HEL-1518: thrown by [[PipelineRunRepository.runGuardAction]] to roll a node's snapshot transaction back untouched. */
  final case class RunNoLongerOpen(state: RunState) extends RuntimeException(s"Run is no longer open ($state)")

  /** One run finalized by [[PipelineRunRepository.reapStaleRunsInternal]] (HEL-1511). */
  final case class ReapedRun(runId: PipelineRunId, pipelineId: PipelineId, ownerId: UserId, startedAt: Instant, reason: String)

  /** HEL-1503: result of [[PipelineRunRepository.checkRunAuthorizationInternal]]. */
  sealed trait RunAuthorization
  object RunAuthorization {
    case object Authorized extends RunAuthorization
    case object NotAuthorized extends RunAuthorization
    case object PipelineGone extends RunAuthorization
  }

  /** The outcomes of [[PipelineRunRepository.insertRunIfUnderConcurrencyCap]] and
   *  [[PipelineRunRepository.insertGranteeRunIfUnderOwnerCap]] (HEL-505, HEL-1492). Only `Inserted` admits a
   *  run. `NotAuthorized` (the submitter is not the pipeline's owner or an editor -- a revoked grant) is
   *  deliberately distinct from `CapExceeded`: it maps to `Forbidden`, not a 429. `PipelineGone` (HEL-1503: no such pipeline) maps to `NotFound`. */
  sealed trait ConcurrencyCapResult
  object ConcurrencyCapResult {
    case object Inserted extends ConcurrencyCapResult
    case object CapExceeded extends ConcurrencyCapResult
    case object NotAuthorized extends ConcurrencyCapResult
    /** HEL-1503: the pipeline no longer exists (deleted mid-submit) -- 404, never a 403/500. */
    case object PipelineGone extends ConcurrencyCapResult
  }

  case class PipelineRunRow(
      id: String,
      pipelineId: String,
      status: String,
      startedAt: Instant,
      completedAt: Option[Instant],
      rowCount: Option[Int],
      errorLog: Option[String],
      triggerSource: String,
      // HEL-369: UUID (not String) -- matches the column's REFERENCES
      // api_tokens(id) type; converted to/from the domain-facing
      // ApiTokenId.value string at the repository boundary (insertRunInternal's
      // param, PipelineRunService.history's mapping).
      triggeredByTokenId: Option[UUID] = None,
      // HEL-873 (design.md Decision 2, evaluation-1.md CR1, evaluation-2.md item 2): NULL means
      // "not recorded" -- predates this column or has not reached a terminal status. A present
      // value is an OBJECT, `{"primaryAvailableRowCount": <long|null>, "reads": [...]}` -- NOT a
      // bare JSON array (an earlier cycle's encoding, changed before this column ever shipped to
      // production). `reads` empty means recorded-and-complete; `reads` non-empty means truncated.
      // `PipelineRunService.EmptyTruncationJson` is the canonical recorded-and-complete literal --
      // use it, never a bare `"[]"`, which is NOT an object and therefore decodes to NOT-RECORDED
      // (`PipelineRunQueries.parseTruncationRecord`'s `Try` degrades any non-object value that
      // way, per CR4). Raw JSON text at this layer -- decoded to a `RunTruncationRecord` at the
      // service boundary, mirroring every other `jsonbStringType`-mapped column in this codebase
      // (see `PanelRepository`/`AlertRuleRepository`).
      truncatedReads: Option[String] = None,
      // HEL-1492: the user who submitted the run (owner, editor grantee, the scheduler's synthetic owner, a hook
      // token's user). NULL on rows written before V124.
      triggeredByUserId: Option[UUID] = None,
      // HEL-1511: last liveness stamp; NULL = never stamped (rows predating V126, and dry runs).
      heartbeatAt: Option[Instant] = None,
      // HEL-1579 (V135): per-step row counts as compact JSON text (step id -> count); NULL = not recorded (failed /
      // blocked / reaped / dry-run rows, and rows predating V135).
      stepRowCounts: Option[String] = None
  )

  class PipelineRunTable(tag: Tag) extends Table[PipelineRunRow](tag, "pipeline_runs") {
    def id                 = column[String]("id", O.PrimaryKey)
    def pipelineId         = column[String]("pipeline_id")
    def status             = column[String]("status")
    def startedAt          = column[Instant]("started_at")
    def completedAt        = column[Option[Instant]]("completed_at")
    def rowCount           = column[Option[Int]]("row_count")
    def errorLog           = column[Option[String]]("error_log")
    def triggerSource      = column[String]("trigger_source")
    def triggeredByTokenId = column[Option[UUID]]("triggered_by_token_id")
    // No explicit `jsonbStringType` needed here (unlike a non-Option JSONB column elsewhere in
    // this codebase) -- Slick derives `TypedType[Option[String]]` from the ambient `String`
    // column type automatically, and `jsonbStringType`'s mapping is identity at the Scala level
    // anyway (it exists purely to document the column's JSONB-backed intent).
    def truncatedReads     = column[Option[String]]("truncated_reads")

    def triggeredByUserId  = column[Option[UUID]]("triggered_by_user_id")

    def heartbeatAt        = column[Option[Instant]]("heartbeat_at")

    def stepRowCounts      = column[Option[String]]("step_row_counts")

    def * = (id, pipelineId, status, startedAt, completedAt, rowCount, errorLog, triggerSource, triggeredByTokenId, truncatedReads, triggeredByUserId, heartbeatAt, stepRowCounts).mapTo[PipelineRunRow]
  }


  case class PipelineRunAssertionRow(
      id: String,
      runId: String,
      stepId: String,
      kind: String,
      field: Option[String],
      severity: String,
      passed: Boolean,
      observed: Option[String],
      message: Option[String]
  )

  class PipelineRunAssertionTable(tag: Tag) extends Table[PipelineRunAssertionRow](tag, "pipeline_run_assertions") {
    def id       = column[String]("id", O.PrimaryKey)
    def runId    = column[String]("run_id")
    def stepId   = column[String]("step_id")
    def kind     = column[String]("kind")
    def field    = column[Option[String]]("field")
    def severity = column[String]("severity")
    def passed   = column[Boolean]("passed")
    def observed = column[Option[String]]("observed")
    def message  = column[Option[String]]("message")
    /** Read-only: ordering key of the assertion reads (all rows of a batch share the insert transaction's `now()`). */
    def createdAt = column[Instant]("created_at")

    def * = (id, runId, stepId, kind, field, severity, passed, observed, message).mapTo[PipelineRunAssertionRow]
  }
}
