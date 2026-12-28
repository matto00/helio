package com.helio.services.auth

import com.github.t3hnar.bcrypt._
import com.helio.api.http.RequestValidation
import com.helio.domain.model.{AuditSource, User, UserId}
import com.helio.infrastructure.email.EmailLinkDelivery
import com.helio.infrastructure.persistence.auth.EmailLinkTokenRepository
import com.helio.infrastructure.persistence.auth.EmailLinkTokenRepository.{ConsumeFailure, IssueLimits, Issued, Revoked}
import com.helio.infrastructure.persistence.auth.UserRepository
import com.helio.services.audit.AuditService
import org.apache.pekko.actor.Scheduler
import org.slf4j.LoggerFactory
import spray.json.{JsNumber, JsObject, JsValue}

import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.concurrent.{ExecutionContext, Future, blocking}
import scala.util.{Failure, Success, Try}

/** HEL-1716: password reset by email.
 *
 *  [[request]] decides everything it answers from the address's shape and from configuration alone, then starts ONE background job
 *  and returns: no lookup, count, token insert or send is awaited by the answer, so status, body, headers and time cannot depend on
 *  the account (design D1). The job swallows every failure and its log text is fixed, so no log line names an address, an account, a
 *  token or which branch ran. [[confirm]] uses a link: it checks the password rule first, then the token without any lock, runs
 *  bcrypt outside any transaction and only for a live token, then lets the token store do the whole reset in one transaction. */
final class PasswordResetService(
    userRepo: UserRepository,
    tokenRepo: EmailLinkTokenRepository,
    verification: EmailVerificationService,
    delivery: Option[EmailLinkDelivery],
    auditService: AuditService,
    scheduler: Scheduler,
    sendDeadline: FiniteDuration = 12.seconds
)(implicit ec: ExecutionContext) {
  import PasswordResetService._

  private val log     = LoggerFactory.getLogger(getClass)
  private val sending = new EmailLinkSending(tokenRepo, auditService, scheduler, sendDeadline)

  /** From configuration only (the availability route and the request route's 503 use it). */
  def available: Boolean = delivery.isDefined

  private def audit(userId: UserId, action: String, metadata: JsValue = JsObject.empty): Unit =
    if (auditService != null) auditService.record(Some(userId), None, AuditSource.Ui, action, "user", Some(userId.value), metadata)

  /** D6: numbers only, named for what they count (an MCP client without the refresh grant has no family and counts only as an
   *  access token). Never a token value, hash or name. */
  private def revocationCounts(r: Revoked): JsValue =
    JsObject("sessionsEnded" -> JsNumber(r.sessions), "accessTokensRevoked" -> JsNumber(r.accessTokens), "refreshFamiliesRevoked" -> JsNumber(r.refreshFamilies),
      "webhookTokensRevoked" -> JsNumber(r.webhookTokens), "webhookSigningSecretsRevoked" -> JsNumber(r.webhookSigningSecrets))

  /** Validates the address, checks that email is configured, starts the background job and returns at once. */
  def request(rawEmail: String): Either[PasswordResetRequestError, Unit] =
    RequestValidation.validEmail(rawEmail) match {
      case None                      => Left(PasswordResetRequestError.InvalidEmail)
      case Some(_) if delivery.isEmpty => Left(PasswordResetRequestError.Unavailable)
      case Some(email) =>
        startJob(email)
        Right(())
    }

  /** Off the request thread; never awaited, never fails, and logs only fixed text. */
  private def startJob(email: String): Unit =
    InFlightJobs.track(Future(()).flatMap(_ => run(email))).failed.foreach(e => log.warn("A password reset request could not be completed ({})", e.getClass.getSimpleName))

  /** D2: no password hash and a Google id -> the Google notice; a hash and an unverified address -> the verification link; a hash ->
   *  the reset link; neither -> nothing. */
  private def run(email: String): Future[Unit] =
    userRepo.findByEmail(email).flatMap {
      case None => Future.unit
      case Some(user) =>
        userRepo.getPasswordHash(user.id).flatMap {
          case None if user.googleId.isDefined         => sendGoogleNotice(user)
          case Some(_) if user.emailVerifiedAt.isEmpty => verification.sendForPasswordReset(user.id)
          case Some(_)                                 => sendResetLink(user)
          case None                                    => Future.unit
        }
    }

  private def sendResetLink(user: User): Future[Unit] = {
    val raw  = EmailLinkTokens.generate()
    val hash = EmailLinkTokens.hash(raw)
    tokenRepo.issue(user.id, EmailLinkPurpose.ResetPassword, hash, ResetLimits).flatMap {
      case Issued(address) =>
        val d = delivery.get
        sending.deliver(d, user.id, address, PasswordResetMessages.ResetSubject, PasswordResetMessages.resetBody(d.origin, raw), hash, RequestedAction).map(_ => ())
      case _ => Future.unit
    }
  }

  /** The row only counts the notice toward its limit: it is stored already superseded, under the hash of a random value that is
   *  thrown away, so it can never be used. */
  private def sendGoogleNotice(user: User): Future[Unit] = {
    val hash = EmailLinkTokens.hash(EmailLinkTokens.generate())
    tokenRepo.issue(user.id, EmailLinkPurpose.ResetPassword, hash, GoogleNoticeLimits, carriesLink = false).flatMap {
      case Issued(address) =>
        val d = delivery.get
        sending.deliver(d, user.id, address, PasswordResetMessages.GoogleSubject, PasswordResetMessages.googleBody(d.origin), hash, GoogleNoticeAction, carriesLink = false).map(_ => ())
      case _ => Future.unit
    }
  }

  /** Uses a link. `Right` only after the reset transaction committed; the audit row and the notice mail follow it and can change
   *  nothing about the answer. */
  def confirm(rawToken: String, password: String): Future[Either[PasswordResetConfirmError, Unit]] =
    RequestValidation.passwordProblem(password) match {
      case Some(problem) => Future.successful(Left(PasswordResetConfirmError.WeakPassword(problem)))
      case None if rawToken.isEmpty || rawToken.length > MaxTokenLength => Future.successful(Left(PasswordResetConfirmError.Invalid))
      case None =>
        val tokenHash = EmailLinkTokens.hash(rawToken)
        tokenRepo.classify(tokenHash, EmailLinkPurpose.ResetPassword).flatMap {
          case Some(failure) => Future.successful(Left(refusal(failure)))
          case None =>
            Future(blocking(password.bcryptBounded(AuthService.BCryptWorkFactor))).flatMap { newHash =>
              tokenRepo.consumeResetPassword(tokenHash, newHash).map {
                case Right(consumed) =>
                  audit(consumed.token.userId, ResetAction, revocationCounts(consumed.revoked))
                  sendNotice(consumed.token.email)
                  Right(())
                case Left(failure) => Left(refusal(failure))
              }
            }
        }
    }

  private def refusal(failure: ConsumeFailure): PasswordResetConfirmError = failure match {
    case ConsumeFailure.Expired => PasswordResetConfirmError.Expired
    case ConsumeFailure.Used    => PasswordResetConfirmError.Used
    case ConsumeFailure.Unknown => PasswordResetConfirmError.Invalid
  }

  /** One "your password was changed" email, after the commit, never awaited, never retried. A refusal, a failed future, a throwing
   *  or a never-answering sender changes nothing; the log text is fixed (no address). */
  private def sendNotice(email: String): Unit =
    delivery.foreach { d =>
      val unsent = () => log.warn("A password changed notice could not be sent")
      Try(d.sender.sendDetailed(Seq(email), PasswordResetMessages.NoticeSubject, PasswordResetMessages.noticeBody(d.origin))) match {
        case Failure(_) => unsent()
        case Success(result) =>
          result.onComplete {
            case Success(Right(())) => ()
            case _                  => unsent()
          }
      }
    }
}

object PasswordResetService {
  /** 60 s between reset links and 3 per rolling HOUR. The window equals the link's lifetime, so an account at its limit always
   *  holds a live link sent within the last hour: a stranger who keeps asking cannot stop the owner from recovering. */
  val ResetLimits: IssueLimits = IssueLimits(minGapSeconds = 60, max = 3, windowSeconds = 3600)
  /** The Google notice: 60 s between notices and 5 per rolling 24 h (no link to protect, so verification's limits). */
  val GoogleNoticeLimits: IssueLimits = IssueLimits(minGapSeconds = 60, max = 5, windowSeconds = 24 * 3600)

  private val MaxTokenLength     = 128
  private val RequestedAction    = "auth.password_reset.requested"
  private val GoogleNoticeAction = "auth.password_reset.google_notice"
  private val ResetAction        = "auth.password_reset"
}
