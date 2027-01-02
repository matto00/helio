package com.helio.infrastructure.persistence.account

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}

/** HEL-562 D7/D10/D12: the deletion job rows (`account_deletions`, deny-all on the app pool, so every access is privileged)
 *  and the last transaction. All times come from the caller's clock. */
class AccountDeletionJobRepository(ctx: DbContext, audit: AuditEventRepository)(implicit ec: ExecutionContext) {

  import AccountDeletionJobRepository._

  /** Claims one due job under a fresh lease and counts the attempt AT THE CLAIM, so a job that kills its process counts.
   *  The one that has WAITED longest goes first (due since, or its lease ran out): by request time, jobs that hang for good
   *  would be claimed again after every lease and a newer job never. */
  def claim(now: Instant, leaseSeconds: Long): Future[Option[Job]] = {
    val nowTs   = Timestamp.from(now)
    val untilTs = Timestamp.from(now.plusSeconds(leaseSeconds))
    ctx.withSystemContext(
      sql"""UPDATE account_deletions SET attempts = attempts + 1, lease_id = gen_random_uuid(), lease_until = $untilTs
            WHERE id = (SELECT id FROM account_deletions
                        WHERE not_before <= $nowTs AND (lease_until IS NULL OR lease_until < $nowTs)
                        ORDER BY coalesce(lease_until, not_before), requested_at LIMIT 1 FOR UPDATE SKIP LOCKED)
            RETURNING id::text, user_id::text, attempts, lease_id::text"""
        .as[(String, String, Int, String)].headOption
    ).map(_.map { case (id, user, attempts, lease) => Job(id, UserId(user), attempts, lease) })
  }

  /** Extends this worker's lease and records the step it is at, so a job that hangs or kills its process names one; `false`
   *  once another worker has claimed the job (or it is gone). */
  def renew(job: Job, step: String, now: Instant, leaseSeconds: Long): Future[Boolean] = {
    val untilTs = Timestamp.from(now.plusSeconds(leaseSeconds))
    val (id, lease) = (job.id, job.leaseId)
    ctx.withSystemContext(
      sqlu"UPDATE account_deletions SET lease_until = $untilTs, last_step = $step WHERE id = $id::uuid AND lease_id = $lease::uuid"
    ).map(_ == 1)
  }

  def fail(job: Job, step: String, notBefore: Instant): Future[Unit] = {
    val ts          = Timestamp.from(notBefore)
    val (id, lease) = (job.id, job.leaseId)
    ctx.withSystemContext(
      sqlu"""UPDATE account_deletions SET last_step = $step, not_before = $ts, lease_id = NULL, lease_until = NULL
             WHERE id = $id::uuid AND lease_id = $lease::uuid"""
    ).map(_ => ())
  }

  /** Takes the jobs requested at or before `cutoff` that are due for an email and sets the time of their next one, in ONE
   *  statement: of two instances that ask at once only one gets a job. A row that another transaction holds is skipped, so
   *  the long last transaction of a job never holds up a pass. Oldest request first. */
  def claimNotices(cutoff: Instant, now: Instant, nextAt: Instant): Future[Seq[StuckJob]] = {
    val cutoffTs = Timestamp.from(cutoff)
    val nowTs    = Timestamp.from(now)
    val nextTs   = Timestamp.from(nextAt)
    ctx.withSystemContext(
      sql"""UPDATE account_deletions SET owner_notice_after = $nextTs
            WHERE id IN (SELECT id FROM account_deletions
                         WHERE requested_at <= $cutoffTs AND (owner_notice_after IS NULL OR owner_notice_after <= $nowTs)
                         FOR UPDATE SKIP LOCKED)
            RETURNING id::text, last_step, attempts, requested_at"""
        .as[(String, Option[String], Int, Timestamp)]
    ).map(_.map { case (id, step, attempts, at) => StuckJob(id, step, attempts, at.toInstant) }.sortBy(j => (j.requestedAt, j.id)))
  }

  /** Moves the next email of `ids` to `retryAt`, only where it is still the time `claimed` that [[claimNotices]] wrote: a
   *  later claim stays. `claimed` must have no more than the microseconds Postgres keeps. */
  def releaseNotices(ids: Seq[String], claimed: Instant, retryAt: Instant): Future[Unit] = {
    val claimedTs = Timestamp.from(claimed)
    val retryTs   = Timestamp.from(retryAt)
    ctx.withSystemContext(DBIO.sequence(ids.map { id =>
      sqlu"UPDATE account_deletions SET owner_notice_after = $retryTs WHERE id = $id::uuid AND owner_notice_after = $claimedTs"
    })).map(_ => ())
  }

  /** Jobs requested before `cutoff`: (job id, last step, request time). */
  def olderThan(cutoff: Instant): Future[Seq[(String, Option[String], Instant)]] = {
    val ts = Timestamp.from(cutoff)
    ctx.withSystemContext(
      sql"SELECT id::text, last_step, requested_at FROM account_deletions WHERE requested_at < $ts"
        .as[(String, Option[String], Timestamp)]
    ).map(_.map { case (id, step, at) => (id, step, at.toInstant) })
  }

  /** D10: the user row and everything that still cascades from it go, with the completion audit entry, or neither. Refused
   *  while a source is left: its cascade would reach pipelines of other users. Anything created meanwhile fails the delete
   *  on a NO ACTION key, and the next attempt finds it. */
  def removeUser(userId: UserId): Future[Unit] = {
    val uid = userId.value
    val action =
      for {
        _    <- sql"SELECT 1 FROM users WHERE id = $uid::uuid FOR UPDATE".as[Int]
        left <- sql"SELECT count(*) FROM data_sources WHERE owner_id = $uid::uuid".as[Int].head
        _    <- if (left > 0) DBIO.failed(new SourcesRemain) else DBIO.successful(())
        n    <- sqlu"DELETE FROM users WHERE id = $uid::uuid AND deletion_requested_at IS NOT NULL"
        _    <- if (n == 1) audit.appendAction(AccountDeletionRequestRepository.auditEvent(userId, "account.deletion.complete"))
                else DBIO.successful(())
      } yield ()
    ctx.withSystemContext(action)
  }
}

object AccountDeletionJobRepository {
  final case class Job(id: String, userId: UserId, attempts: Int, leaseId: String)

  /** An unfinished job an email names. It holds no user id. */
  final case class StuckJob(id: String, lastStep: Option[String], attempts: Int, requestedAt: Instant)

  final class SourcesRemain extends RuntimeException("the account still owns data sources")
}
