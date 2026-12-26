package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.{PipelineId, UserId}
import com.helio.infrastructure.persistence.DbContext
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}

/** HEL-604 (design D7a): how a webhook delivery arms the auto-run debounce row. A dataset write pushes a pending run
 *  forward, so a steady sender would push it for ever; a delivery never moves a pending run, and its due time keeps
 *  [[DeliverySpacing]] from the pipeline's last auto-run and from the owner's other delivery-armed runs.
 *
 *  Lock order: the OWNER's advisory lock, then the debounce row. Privileged callsite throughout, as
 *  `upsertDebounce`: a pipeline reading the source may belong to another user than the source. */
private[pipelines] trait DebounceDeliveryOps { self: PipelineAutoRunDebounceRepository =>

  protected def deliveryContext: DbContext
  protected def spacing: DeliverySpacing
  protected def announceArmed(pipelineId: PipelineId, fireAt: Instant): Unit

  private implicit def deliveryEc: ExecutionContext = executionContext
  protected def executionContext: ExecutionContext

  /** Arms (or keeps) the pipeline's pending auto-run after a committed delivery. `owner` is the PIPELINE's owner; `clock`
   *  is read after the lock is held. The armed-row listener is told the row's own due time, and only a future one. */
  def armForDelivery(pipelineId: PipelineId, owner: UserId, writer: UserId, clock: () => Instant): Future[Unit] =
    deliveryContext
      .withSystemContext(lockOwner(owner).flatMap(_ => arm(pipelineId, owner, writer, clock)))
      .map(fireAt => if (fireAt.isAfter(clock())) announceArmed(pipelineId, fireAt))

  /** A guard rejection of a delivery-armed row: the refused runs keep their spacing instead of all firing at the next
   *  window. The retry time is searched from the Retry-After, which `not_before` keeps for a later dataset write.
   *  `None`: the claimed row is not delivery-armed (or the claim is gone), so it is re-armed as any other row. */
  protected def rearmDeliveryArmed(
      pipelineId: PipelineId,
      claimedAt: Instant,
      retryAfter: Instant,
      maxRetries: Int,
      now: Instant
  ): DBIO[Option[RearmOutcome]] = {
    val pid       = pipelineId.value
    val claimedTs = Timestamp.from(claimedAt)
    sql"""SELECT p.owner_id::text FROM pipeline_auto_run_debounce d JOIN pipelines p ON p.id = d.pipeline_id
          WHERE d.pipeline_id = $pid AND d.claimed_at = $claimedTs AND d.armed_by_delivery""".as[String].headOption.flatMap {
      case None => DBIO.successful(None)
      case Some(ownerId) =>
        val owner = UserId(ownerId)
        lockOwner(owner).flatMap { _ =>
          sql"""SELECT guard_retry_count FROM pipeline_auto_run_debounce
                WHERE pipeline_id = $pid AND claimed_at = $claimedTs FOR UPDATE""".as[Int].headOption.flatMap {
            case None => DBIO.successful(RearmOutcome.Superseded)
            case Some(count) if count >= maxRetries =>
              sqlu"DELETE FROM pipeline_auto_run_debounce WHERE pipeline_id = $pid AND claimed_at = $claimedTs"
                .map(_ => RearmOutcome.Exhausted(count))
            case Some(count) =>
              nextDeliveryTime(pipelineId, owner, now, notBefore = Some(retryAfter)).flatMap { due =>
                val dueTs   = Timestamp.from(due)
                val retryTs = Timestamp.from(retryAfter)
                sqlu"""UPDATE pipeline_auto_run_debounce
                       SET fire_at = $dueTs, not_before = $retryTs, claimed_at = NULL, guard_retry_count = guard_retry_count + 1
                       WHERE pipeline_id = $pid AND claimed_at = $claimedTs""".map(_ => RearmOutcome.Rearmed(count + 1))
              }
          }.map(Some(_))
        }
    }
  }

  /** Its own statement, on purpose: a lock taken in the statement that reads the occupied times would leave that read
   *  with a snapshot older than the lock, and concurrent sessions would pick the same time. */
  protected def lockOwner(owner: UserId): DBIO[Unit] =
    sql"SELECT pg_advisory_xact_lock(hashtext(${"webhook-auto-run:" + owner.value}))::text".as[String].map(_ => ())

  private def arm(pipelineId: PipelineId, owner: UserId, writer: UserId, clock: () => Instant): DBIO[Instant] = {
    val pid = pipelineId.value
    // FOR UPDATE: a claim must not slip between this read and the write below.
    sql"SELECT claimed_at FROM pipeline_auto_run_debounce WHERE pipeline_id = $pid FOR UPDATE"
      .as[Option[Timestamp]].headOption.flatMap {
        case None =>
          nextDeliveryTime(pipelineId, owner, clock(), notBefore = None).flatMap { due =>
            val dueTs = Timestamp.from(due)
            sql"""INSERT INTO pipeline_auto_run_debounce (pipeline_id, fire_at, claimed_at, triggered_by_user_id, armed_by_delivery)
                  VALUES ($pid, $dueTs, NULL, ${writer.value}::uuid, true)
                  ON CONFLICT (pipeline_id) DO NOTHING
                  RETURNING fire_at""".as[Timestamp].headOption.flatMap {
              case Some(at) => DBIO.successful(at.toInstant)
              // A dataset write inserted the row since the read: apply the rules to that row.
              case None     => arm(pipelineId, owner, writer, clock)
            }
          }
        case Some(None) =>
          // Pending: the due time stays. Only the obligation is renewed, so a run already reading cannot cancel it.
          sql"""UPDATE pipeline_auto_run_debounce
                SET guard_retry_count = 0, write_generation = DEFAULT, triggered_by_user_id = ${writer.value}::uuid
                WHERE pipeline_id = $pid
                RETURNING fire_at""".as[Timestamp].head.map(_.toInstant)
        case Some(Some(claimedAt)) =>
          hasOpenAutoRun(pipelineId).flatMap { running =>
            // With no run record yet, the claimed run may be about to start.
            val floor = if (running) None else Some(claimedAt.toInstant.plusSeconds(spacing.pipelineSeconds))
            nextDeliveryTime(pipelineId, owner, clock(), floor).flatMap { due =>
              val dueTs = Timestamp.from(due)
              sql"""UPDATE pipeline_auto_run_debounce
                    SET fire_at = $dueTs, claimed_at = NULL, armed_by_delivery = true, not_before = NULL,
                        guard_retry_count = 0, write_generation = DEFAULT, triggered_by_user_id = ${writer.value}::uuid
                    WHERE pipeline_id = $pid
                    RETURNING fire_at""".as[Timestamp].head.map(_.toInstant)
            }
          }
      }
  }

  private def hasOpenAutoRun(pipelineId: PipelineId): DBIO[Boolean] =
    sql"""SELECT EXISTS (SELECT 1 FROM pipeline_runs
          WHERE pipeline_id = ${pipelineId.value} AND completed_at IS NULL AND trigger_source = 'auto-run')""".as[Boolean].head

  /** The smallest time at least `debounceSeconds` after `now`, at least `pipelineSeconds` after the pipeline's last
   *  auto-run start, not before `notBefore`, and `ownerSeconds` away from every delivery-armed due time and recent
   *  auto-run start of the owner's OTHER pipelines. Read from live rows, so a cancelled or replaced run frees its time. */
  protected def nextDeliveryTime(pipelineId: PipelineId, owner: UserId, now: Instant, notBefore: Option[Instant]): DBIO[Instant] = {
    val pid             = pipelineId.value
    val ownPast         = Timestamp.from(now.minusSeconds(spacing.pipelineSeconds))
    val otherPast       = Timestamp.from(now.minusSeconds(spacing.ownerSeconds))
    val lastStart       =
      sql"""SELECT max(started_at) FROM pipeline_runs
            WHERE pipeline_id = $pid AND trigger_source = 'auto-run' AND started_at > $ownPast""".as[Option[Timestamp]].head
    val occupiedByOwner =
      sql"""SELECT d.fire_at FROM pipeline_auto_run_debounce d JOIN pipelines p ON p.id = d.pipeline_id
            WHERE p.owner_id = ${owner.value}::uuid AND p.id <> $pid AND d.armed_by_delivery
            UNION ALL
            SELECT r.started_at FROM pipeline_runs r JOIN pipelines p ON p.id = r.pipeline_id
            WHERE p.owner_id = ${owner.value}::uuid AND p.id <> $pid AND r.trigger_source = 'auto-run' AND r.started_at > $otherPast"""
        .as[Timestamp]
    lastStart.zip(occupiedByOwner).map { case (last, occupied) =>
      val floors = Vector(Some(now.plusSeconds(spacing.debounceSeconds)), notBefore,
        last.map(_.toInstant.plusSeconds(spacing.pipelineSeconds))).flatten
      // Ascending, so one pass suffices: a time moved past one occupied slot can only meet later ones.
      occupied.map(_.toInstant).sorted.foldLeft(floors.max) { (due, taken) =>
        val clashes = due.isAfter(taken.minusSeconds(spacing.ownerSeconds)) && due.isBefore(taken.plusSeconds(spacing.ownerSeconds))
        if (clashes) taken.plusSeconds(spacing.ownerSeconds) else due
      }
    }
  }
}
