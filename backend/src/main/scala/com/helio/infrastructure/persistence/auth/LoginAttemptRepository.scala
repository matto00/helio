package com.helio.infrastructure.persistence.auth

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.auth.LoginThrottleConfig
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}

/** HEL-499: persistence of the email-keyed failed-login counter (`login_attempts`, V152).
 *
 *  Every access goes through `ctx.withSystemContext` (the privileged, BYPASSRLS pool): the rows are written by
 *  unauthenticated requests, before any identity exists, and the table's deny-all policy makes that the only path.
 *  Time is passed in (never read from the database clock) so the injected `Clock` drives windows and cooldowns in tests.
 *
 *  Admission is charge-before-check: ONE transaction runs a single locking upsert that always
 *  returns the email's row (creating it if absent; Postgres retries the insert if a concurrent delete removed the row
 *  while it waited) and holds that row's lock until commit. It then either refuses (a live lock; the upsert wrote only
 *  a no-op row version, no value changes) or charges one attempt, so concurrent requests can never exceed the configured maximum. A
 *  caller then [[reset]]s on an established session, [[refund]]s a charge that turned out to be an MFA challenge, or lets
 *  the charge stand as a failure. */
class LoginAttemptRepository(ctx: DbContext)(implicit ec: ExecutionContext) {
  import LoginAttemptRepository._

  def admit(emailKey: String, now: Instant, cfg: LoginThrottleConfig): Future[Admission] = {
    val nowTs = Timestamp.from(now)
    // HEL-1989: ONE statement creates-or-locks the row and returns it. A plain `DO NOTHING` insert followed by a
    // `SELECT ... FOR UPDATE` could wake to a row a concurrent `reset`/`cleanupStale` had just deleted (no row, a 500);
    // `DO UPDATE` waits on the conflicting row's lock and, if that row was deleted meanwhile, inserts a fresh one, so
    // exactly one row always comes back and stays locked until `decide`'s write commits.
    val action = for {
      row <- sql"""INSERT INTO login_attempts (email_key, failure_count, window_started_at)
                   VALUES ($emailKey, 0, $nowTs)
                   ON CONFLICT (email_key) DO UPDATE SET failure_count = login_attempts.failure_count
                   RETURNING failure_count, window_started_at, locked_until""".as[(Int, Timestamp, Option[Timestamp])].head
      out <- decide(emailKey, row, now, cfg)
    } yield out
    // No request-bound user exists for a pre-authentication attempt; login_attempts' deny-all policy makes the privileged pool the only path.
    ctx.withSystemContext(action)
  }

  private def decide(emailKey: String, row: (Int, Timestamp, Option[Timestamp]), now: Instant, cfg: LoginThrottleConfig): DBIO[Admission] = {
    val (count, windowStart, lockedUntil) = row
    val lockEnd = lockedUntil.map(_.toInstant)
    if (lockEnd.exists(_.isAfter(now))) {
      val remainingMs = lockEnd.get.toEpochMilli - now.toEpochMilli
      DBIO.successful(Refused(math.max(1L, (remainingMs + 999L) / 1000L)))
    } else {
      val expired = lockEnd.isDefined || !windowStart.toInstant.plusSeconds(cfg.windowSeconds).isAfter(now)
      val base    = if (expired) 0 else count
      val start   = if (expired) now else windowStart.toInstant
      val next    = base + 1
      val lockTs  = if (next >= cfg.maxFailures) Some(Timestamp.from(now.plusSeconds(cfg.lockoutSeconds))) else None
      sqlu"UPDATE login_attempts SET failure_count = $next, window_started_at = ${Timestamp.from(start)}, locked_until = $lockTs WHERE email_key = $emailKey"
        .map(_ => Admitted(next))
    }
  }

  /** Gives back one charge (an MFA challenge is neither a failure nor a success) and lifts a lock that charge caused. */
  def refund(emailKey: String, cfg: LoginThrottleConfig): Future[Unit] = {
    val max = cfg.maxFailures
    // Same privileged-pool justification as `admit`.
    ctx.withSystemContext(
      sqlu"""UPDATE login_attempts
             SET failure_count = GREATEST(failure_count - 1, 0),
                 locked_until  = CASE WHEN failure_count - 1 < $max THEN NULL ELSE locked_until END
             WHERE email_key = $emailKey"""
    ).map(_ => ())
  }

  /** An established session clears the count and any lock. */
  def reset(emailKey: String): Future[Unit] =
    // Same privileged-pool justification as `admit`.
    ctx.withSystemContext(sqlu"DELETE FROM login_attempts WHERE email_key = $emailKey").map(_ => ())

  /** Deletes rows whose lock is over and whose window has expired (run on the scheduler tick). */
  def cleanupStale(now: Instant, cfg: LoginThrottleConfig): Future[Int] = {
    val nowTs = Timestamp.from(now)
    val cutoff = Timestamp.from(now.minusSeconds(cfg.windowSeconds))
    // Privileged, cross-email sweep: no single request context could see every row.
    ctx.withSystemContext(
      sqlu"""DELETE FROM login_attempts
             WHERE (locked_until IS NULL OR locked_until <= $nowTs) AND window_started_at <= $cutoff"""
    )
  }
}

object LoginAttemptRepository {
  /** HEL-1716 D7: a completed password reset clears the email's count and lock, but only for an account without enabled MFA (with
   *  MFA the same count bounds guesses of its codes, so a reset must not hand out fresh ones). One statement; composable into the
   *  reset transaction. */
  def clearUnlessMfa(emailKey: String, userId: UserId): DBIO[Int] = {
    val uid = userId.value
    sqlu"""DELETE FROM login_attempts WHERE email_key = $emailKey
           AND NOT EXISTS (SELECT 1 FROM user_mfa WHERE user_id = $uid::uuid AND enabled)"""
  }

  sealed trait Admission
  final case class Admitted(count: Int)             extends Admission
  final case class Refused(retryAfterSeconds: Long) extends Admission
}
