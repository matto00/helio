package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.DbContext
import com.helio.domain.model.{PipelineId, UserId}
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal
import org.slf4j.LoggerFactory

/** Persistence for the dataset-write auto-run debounce state (HEL-1093 design.md Decision 1) --
 *  `pipeline_auto_run_debounce` (V110) has one row per pipeline with a pending debounce window.
 *
 *  Every access is `DbContext.withSystemContext` (the privileged pool) -- both the write-time
 *  push-forward ([[upsertDebounce]]) and the tick-time claim/release ([[claimDue]]/
 *  [[releaseClaim]]) are privileged operations with no single request-bound user guaranteed to
 *  match the pipeline owner (design.md Context: the dataset writer and the pipeline owner can
 *  differ). RLS is still ENABLEd/FORCEd on the table at the schema level (V110) so a future
 *  caller reaching it over the app pool still degrades safely to "no rows visible".
 *
 *  [[claimDue]] is the exclusivity primitive this ticket's owner ruling requires (a genuinely
 *  atomic claim, not a TOCTOU-prone read-then-fire check like `PipelineSchedulerService`'s own
 *  `hasActiveRunInternal` overlap guard) -- a single `UPDATE ... RETURNING` statement, which
 *  Postgres serializes per matched row: two concurrent claims targeting the same pipeline_id
 *  serialize on that row, and the second one's `WHERE` no longer matches once the first commits. */
class PipelineAutoRunDebounceRepository(
    ctx: DbContext,
    /** HEL-1167 (design.md D1): told after a write arms a row, so the arming instance can wake at `fireAt`. Defaulted to a
     *  no-op so fixtures need not state it. Never invoked by a guard re-arm. */
    onArmed: (PipelineId, Instant) => Unit = (_, _) => (),
    /** HEL-604 (design D7a): the bounds a delivery-armed due time keeps. */
    protected val spacing: DeliverySpacing = DeliverySpacing.fromEnv()
)(implicit ec: ExecutionContext) extends DebounceDeliveryOps {

  private val log = LoggerFactory.getLogger(getClass)

  protected def deliveryContext: DbContext        = ctx
  protected def executionContext: ExecutionContext = ec

  protected def announceArmed(pipelineId: PipelineId, fireAt: Instant): Unit =
    try onArmed(pipelineId, fireAt)
    catch { case NonFatal(ex) => log.warn(s"Auto-run armed-row listener failed for pipeline ${pipelineId.value}", ex) }

  /** Forward-only UPSERT (design.md Decision 2): pushes `fire_at` forward to
   *  `max(current fire_at, fireAt)` and resets `claimed_at` to `NULL` unconditionally. The
   *  `GREATEST` makes the push-forward monotonic even under out-of-order delivery across
   *  instances (two near-simultaneous writes computing slightly different `now` can never move
   *  `fire_at` backward). Resetting `claimed_at = NULL` on EVERY write (not just the first) is
   *  what makes a write arriving mid-fire correct -- see [[releaseClaim]]'s doc. HEL-1504: it also
   *  resets `guard_retry_count` to 0 -- a fresh write is a new obligation with a new retry allowance.
   *
   *  HEL-1784: `writer` is the user whose write armed this window; the last writer wins (stored on insert and on
   *  conflict). It has no default so a caller cannot silently drop the attribution.
   *
   *  HEL-604 (design D7a): a due time a delivery set does not delay a write. On such a row the write takes its own
   *  `fireAt`, or the Retry-After kept in `not_before` if that is later; every other row behaves as before. */
  def upsertDebounce(pipelineId: PipelineId, fireAt: Instant, writer: UserId): Future[Unit] = {
    val fireAtTs = Timestamp.from(fireAt)
    ctx.withSystemContext(
      sqlu"""INSERT INTO pipeline_auto_run_debounce (pipeline_id, fire_at, claimed_at, triggered_by_user_id)
             VALUES (${pipelineId.value}, $fireAtTs, NULL, ${writer.value}::uuid)
             ON CONFLICT (pipeline_id) DO UPDATE
               SET fire_at    = GREATEST(CASE WHEN pipeline_auto_run_debounce.armed_by_delivery
                                              THEN pipeline_auto_run_debounce.not_before
                                              ELSE pipeline_auto_run_debounce.fire_at END, EXCLUDED.fire_at),
                   armed_by_delivery = false,
                   not_before = NULL,
                   claimed_at = NULL,
                   guard_retry_count = 0,
                   write_generation = EXCLUDED.write_generation,
                   triggered_by_user_id = EXCLUDED.triggered_by_user_id"""
    // HEL-1167 (design.md D1): inside this `.map` so the listener runs only after the upsert succeeded; a throwing
    // listener must never fail the write (HEL-1096 awaits this future for the write response).
    ).map(_ => announceArmed(pipelineId, fireAt))
  }

  /** HEL-1167 (design.md D3): [[claimDue]]'s single atomic statement narrowed to ONE pipeline's write-armed row
   *  (`guard_retry_count = 0`), so a deadline wake never claims another pipeline's row or a guard re-armed row (those stay
   *  tick-owned). Same exclusivity: a row claimed by any pass is not returned again until released or stale. */
  def claimDueForPipeline(pipelineId: PipelineId, now: Instant, staleClaimAfter: Instant): Future[Vector[ClaimedAutoRun]] = {
    val nowTs   = Timestamp.from(now)
    val staleTs = Timestamp.from(staleClaimAfter)
    ctx.withSystemContext(
      sql"""UPDATE pipeline_auto_run_debounce
            SET claimed_at = $nowTs
            WHERE pipeline_id = ${pipelineId.value}
              AND guard_retry_count = 0
              AND fire_at <= $nowTs
              AND (claimed_at IS NULL OR claimed_at < $staleTs)
            RETURNING pipeline_id, claimed_at, triggered_by_user_id::text"""
        .as[(String, Timestamp, Option[String])]
    ).map(_.map { case (pid, claimedAt, writer) => ClaimedAutoRun(PipelineId(pid), claimedAt.toInstant, writer.map(UserId(_))) }.toVector)
  }

  /** HEL-1739 (design.md D2): the pending row's current write generation, read as its own statement
   *  just before a real run is admitted. `None` when no auto-run is pending. */
  def pendingWriteGeneration(pipelineId: PipelineId): Future[Option[Long]] =
    ctx.withSystemContext(
      sql"""SELECT write_generation FROM pipeline_auto_run_debounce
            WHERE pipeline_id = ${pipelineId.value}""".as[Long].headOption
    )

  /** HEL-1739 (design.md D3): compare-and-delete on the write generation a run snapshotted. Matches
   *  zero rows if a later write re-armed the row (new generation) or the row is already gone. It
   *  deliberately ignores `claimed_at`: a claim held by the firer simply finds nothing to release. */
  def cancelIfGeneration(pipelineId: PipelineId, generation: Long): Future[Int] =
    ctx.withSystemContext(
      sqlu"""DELETE FROM pipeline_auto_run_debounce
             WHERE pipeline_id = ${pipelineId.value} AND write_generation = $generation"""
    )

  /** Atomically claims every row due to fire at or before `now` that is not already claimed (or
   *  whose claim is stale -- older than `staleClaimAfter`, a self-healing fallback for a claim
   *  whose process crashed before reaching [[releaseClaim]]). Returns each claimed pipeline's id
   *  paired with the EXACT `claimed_at` token this call wrote, which the caller must hand back to
   *  [[releaseClaim]] unchanged (compare-and-delete), and (HEL-1784) the last writer stored on the row, if any. */
  def claimDue(now: Instant, staleClaimAfter: Instant): Future[Vector[ClaimedAutoRun]] = {
    val nowTs   = Timestamp.from(now)
    val staleTs = Timestamp.from(staleClaimAfter)
    ctx.withSystemContext(
      sql"""UPDATE pipeline_auto_run_debounce
            SET claimed_at = $nowTs
            WHERE fire_at <= $nowTs
              AND (claimed_at IS NULL OR claimed_at < $staleTs)
            RETURNING pipeline_id, claimed_at, triggered_by_user_id::text"""
        .as[(String, Timestamp, Option[String])]
    ).map(_.map { case (pid, claimedAt, writer) => ClaimedAutoRun(PipelineId(pid), claimedAt.toInstant, writer.map(UserId(_))) }.toVector)
  }

  /** Compare-and-delete on the exact `claimed_at` token [[claimDue]] returned -- NOT an
   *  unconditional `DELETE ... WHERE pipeline_id = ?`. If a new write arrives DURING this fire
   *  (between claim and release), [[upsertDebounce]]'s unconditional `claimed_at = NULL` reset
   *  means the row's `claimed_at` no longer matches `claimedAt` by the time this runs -- so this
   *  DELETE matches zero rows and the fresh pending write survives this tick's cleanup instead of
   *  being silently discarded (design.md Decision 3 step 4). Always called by the caller
   *  regardless of whether the claimed pipeline actually fired, was skipped for overlap, or was
   *  guard-rejected -- EXCEPT (HEL-1504) an active-run skip, which [[unclaim]]s, and a guard rejection,
   *  which [[rearmAfterGuardRejection]]s: both keep the pending write instead of discarding it. */
  def releaseClaim(pipelineId: PipelineId, claimedAt: Instant): Future[Unit] = {
    val claimedTs = Timestamp.from(claimedAt)
    ctx.withSystemContext(
      sqlu"""DELETE FROM pipeline_auto_run_debounce WHERE pipeline_id = ${pipelineId.value} AND claimed_at = $claimedTs"""
    ).map(_ => ())
  }

  /** HEL-1504 (design.md D1): hands a claim back WITHOUT deleting the row -- `claimed_at` returns to
   *  `NULL`, `fire_at` and `guard_retry_count` are untouched, so the next tick re-claims the (still
   *  due) row. Used when the pipeline already has an active run: the write stays pending until that
   *  run completes. Compare-on-token like [[releaseClaim]]: if a fresh write already reset
   *  `claimed_at`, this matches zero rows, harmlessly. */
  def unclaim(pipelineId: PipelineId, claimedAt: Instant): Future[Unit] = {
    val claimedTs = Timestamp.from(claimedAt)
    ctx.withSystemContext(
      sqlu"""UPDATE pipeline_auto_run_debounce SET claimed_at = NULL
             WHERE pipeline_id = ${pipelineId.value} AND claimed_at = $claimedTs"""
    ).map(_ => ())
  }

  /** HEL-1504 (design.md D2): after a pipeline-run guard rejection, ONE compare-on-token statement
   *  either re-arms the row (`fire_at = fireAt`, `claimed_at = NULL`, `guard_retry_count + 1`) while
   *  `guard_retry_count < maxRetries`, or deletes it once the allowance is spent. A token mismatch
   *  (a fresh write re-armed the row, or another instance took over a stale claim) changes nothing and reports
   *  [[RearmOutcome.Superseded]].
   *
   *  HEL-604 (design D7a): a delivery-armed row is re-armed no earlier than `fireAt` but spaced from the owner's other
   *  delivery runs ([[rearmDeliveryArmed]]); `now` bounds that search. Every other row is set to `fireAt` exactly. */
  def rearmAfterGuardRejection(
      pipelineId: PipelineId,
      claimedAt: Instant,
      fireAt: Instant,
      maxRetries: Int,
      now: Instant = Instant.now()
  ): Future[RearmOutcome] = {
    val claimedTs = Timestamp.from(claimedAt)
    val fireAtTs  = Timestamp.from(fireAt)
    val rearm =
      sql"""UPDATE pipeline_auto_run_debounce
            SET fire_at = $fireAtTs, claimed_at = NULL, guard_retry_count = guard_retry_count + 1
            WHERE pipeline_id = ${pipelineId.value} AND claimed_at = $claimedTs AND guard_retry_count < $maxRetries
            RETURNING guard_retry_count""".as[Int].headOption
    val exhaust =
      sql"""DELETE FROM pipeline_auto_run_debounce
            WHERE pipeline_id = ${pipelineId.value} AND claimed_at = $claimedTs
            RETURNING guard_retry_count""".as[Int].headOption
    val asAnyRow: DBIO[RearmOutcome] = rearm.flatMap {
      case Some(attempt) => DBIO.successful(RearmOutcome.Rearmed(attempt))
      case None          => exhaust.map {
        case Some(count) => RearmOutcome.Exhausted(count)
        case None        => RearmOutcome.Superseded
      }
    }
    ctx.withSystemContext(
      rearmDeliveryArmed(pipelineId, claimedAt, fireAt, maxRetries, now).flatMap {
        case Some(outcome) => DBIO.successful(outcome)
        case None          => asAnyRow
      }
    )
  }
}

/** One row claimed by [[PipelineAutoRunDebounceRepository.claimDue]]. `triggeredByUserId` is the last writer (HEL-1784);
 *  `None` for a row written before V146 or whose writer was deleted. */
final case class ClaimedAutoRun(pipelineId: PipelineId, claimedAt: Instant, triggeredByUserId: Option[UserId])

/** The outcome of [[PipelineAutoRunDebounceRepository.rearmAfterGuardRejection]] (HEL-1504). */
sealed trait RearmOutcome
object RearmOutcome {
  /** Re-armed; `attempt` is the new `guard_retry_count` (1-based count of re-arms so far). */
  final case class Rearmed(attempt: Int) extends RearmOutcome
  /** The allowance was spent: the row was deleted after `attempts` re-arms. */
  final case class Exhausted(attempts: Int) extends RearmOutcome
  /** The claim token no longer matches (a fresh write re-armed the row, or another instance took over a stale
   *  claim); nothing was changed. */
  case object Superseded extends RearmOutcome
}
