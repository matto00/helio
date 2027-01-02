package com.helio.services.auth

import com.helio.domain.model.{AuditSource, UserId}
import com.helio.domain.util.{Clock, EmailNormalizer}
import com.helio.infrastructure.persistence.auth.LoginAttemptRepository
import com.helio.infrastructure.persistence.auth.LoginAttemptRepository.{Admitted, Refused}
import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import org.slf4j.LoggerFactory

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** HEL-499: email-keyed failed-login lockout for password login and the MFA verify step. [[admit]] charges one attempt
 *  before the credential check (atomic in the database, so concurrent guesses cannot exceed the maximum) and answers a
 *  locked email `429` before any lookup, bcrypt or challenge. The returned [[LoginThrottle.Attempt]] then records how the
 *  attempt ended: `failed` keeps the charge (and audits a lockout), `established` clears the count, `challenged` refunds. */
final class LoginThrottle(
    repo: LoginAttemptRepository,
    config: LoginThrottleConfig,
    clock: Clock,
    // Nullable like every optional audit collaborator: absent in fixtures.
    auditService: AuditService = null
)(implicit ec: ExecutionContext) {
  import LoginThrottle._

  private val log = LoggerFactory.getLogger(getClass)

  /** `Left` (a `429` with `Retry-After`) when the email is locked; otherwise the charged attempt. A database failure
   *  fails the future, so the request fails closed rather than skipping the throttle. */
  def admit(email: String): Future[Either[ServiceError, Attempt]] = {
    val normalized = EmailNormalizer.normalize(email)
    val key        = emailKey(normalized)
    repo.admit(key, clock.now(), config).map {
      case Refused(retryAfter) => Left(ServiceError.TooManyRequests(retryAfter, lockoutMessage(retryAfter)))
      case Admitted(count)     => Right(new Charged(key, normalized, count))
    }
  }

  /** Removes stale rows; called from the scheduler tick. */
  def cleanupStale(): Future[Int] = repo.cleanupStale(clock.now(), config)

  private final class Charged(key: String, email: String, count: Int) extends Attempt {
    def failed(reason: String, userId: Option[UserId]): Unit =
      if (count >= config.maxFailures) {
        log.warn("Sign-in lockout started for {} after {} failed attempts", maskEmail(email), Int.box(count))
        if (auditService != null)
          auditService.record(None, None, AuditSource.Ui, "auth.lockout", "user", None, FailedSignIn.metadata(reason, userId))
      }
    def established(): Future[Unit] = swallow("reset", repo.reset(key))
    def challenged(): Future[Unit]  = swallow("refund", repo.refund(key, config))
  }

  // A failed bookkeeping write must not turn a successful sign-in into an error; the count is merely left as charged.
  private def swallow(what: String, f: Future[Unit]): Future[Unit] =
    f.recover { case NonFatal(e) => log.warn("Login attempt {} failed: {}", what, e.toString) }
}

object LoginThrottle {

  /** How one admitted attempt ended. */
  trait Attempt {
    /** The credential check failed: the charge stands. Records `auth.lockout` when this failure reached the maximum, with
     *  the reason ([[FailedSignIn]]) and, where the caller has it, the account (HEL-562 D17: never the address). */
    def failed(reason: String, userId: Option[UserId]): Unit
    /** A session was established: clear the email's count and lock. */
    def established(): Future[Unit]
    /** A correct password led to an MFA challenge: neither a failure nor a success, so give the charge back. */
    def challenged(): Future[Unit]
  }

  /** Used when no throttle is wired. */
  object NoAttempt extends Attempt {
    def failed(reason: String, userId: Option[UserId]): Unit = ()
    def established(): Future[Unit] = Future.unit
    def challenged(): Future[Unit]  = Future.unit
  }

  /** sha256 hex of the normalized email: obfuscation of attacker-supplied values, not a protection claim. */
  def emailKey(email: String): String =
    MessageDigest.getInstance("SHA-256").digest(EmailNormalizer.normalize(email).getBytes(StandardCharsets.UTF_8)).map("%02x".format(_)).mkString

  /** First character of the local part, then `***@` and the domain; no `@` gives `***`. */
  def maskEmail(email: String): String =
    email.indexOf('@') match {
      case i if i >= 1 => s"${email.head}***${email.substring(i)}"
      case _           => "***"
    }

  /** Whole minutes, rounded up, at least 1: the wait is in the body for display; `Retry-After` is also exposed to cross-origin clients through CORS (HEL-1990). */
  def lockoutMessage(retryAfterSeconds: Long): String = {
    val minutes = math.max(1L, (retryAfterSeconds + 59L) / 60L)
    s"Too many sign-in attempts. Try again in $minutes ${if (minutes == 1L) "minute" else "minutes"}."
  }
}
