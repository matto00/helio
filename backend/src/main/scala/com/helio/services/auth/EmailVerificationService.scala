package com.helio.services.auth

import com.helio.domain.model.{AuditSource, AuthenticatedUser, User, UserId}
import com.helio.infrastructure.email.EmailLinkDelivery
import com.helio.infrastructure.persistence.auth.EmailLinkTokenRepository
import com.helio.infrastructure.persistence.auth.EmailLinkTokenRepository.{ConsumeFailure, IssueLimits, Issued, NoSuchUser, TooSoon}
import com.helio.infrastructure.persistence.auth.UserRepository
import com.helio.services.audit.AuditService
import com.helio.services.auth.EmailLinkSending.Outcome
import org.apache.pekko.actor.Scheduler
import org.slf4j.LoggerFactory

import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success, Try}
import scala.util.control.NonFatal

/** HEL-1715: issuing, sending and confirming email-verification links, the welcome email, and the user's wire state.
 *
 *  Sending follows the rule set of [[EmailLinkSending]] (shared with the password reset). Nothing here logs, audits or returns a
 *  raw token. Mail text is fixed ([[EmailVerificationMessages]]). */
final class EmailVerificationService(
    userRepo: UserRepository,
    tokenRepo: EmailLinkTokenRepository,
    delivery: Option[EmailLinkDelivery],
    auditService: AuditService,
    scheduler: Scheduler,
    sendDeadline: FiniteDuration = 12.seconds
)(implicit ec: ExecutionContext) extends EmailVerificationStates {
  import EmailVerificationService._

  private val log     = LoggerFactory.getLogger(getClass)
  private val sending = new EmailLinkSending(tokenRepo, auditService, scheduler, sendDeadline)

  private def audit(userId: UserId, action: String): Unit =
    if (auditService != null) auditService.record(Some(userId), None, AuditSource.Ui, action, "user", Some(userId.value))

  private def deliver(d: EmailLinkDelivery, userId: UserId, email: String, raw: String, hash: String): Future[Outcome] =
    sending.deliver(d, userId, email, EmailVerificationMessages.VerifySubject, EmailVerificationMessages.verifyBody(d.origin, raw), hash, SentAction)

  /** HEL-1716 D2: a reset was requested for this UNVERIFIED password account. The only mail it may get is its verification link,
   *  worded for this case, under the verification limits. Best effort: never fails the caller, answers nothing. */
  def sendForPasswordReset(userId: UserId): Future[Unit] =
    delivery match {
      case None => Future.unit
      case Some(d) =>
        issue(userId).flatMap {
          case Right((raw, hash, email)) =>
            sending.deliver(d, userId, email, EmailVerificationMessages.VerifySubject, EmailVerificationMessages.verifyBodyForPasswordReset(d.origin, raw), hash, SentAction).map(_ => ())
          case Left(_) => Future.unit
        }
    }

  /** The wire state: `verified`, `unavailable` (this server cannot send, whatever links exist), `link_pending`, `no_link`. */
  override def stateOf(user: User): Future[Option[String]] =
    if (user.emailVerifiedAt.isDefined) Future.successful(Some("verified"))
    else if (delivery.isEmpty) Future.successful(Some("unavailable"))
    else tokenRepo.hasLiveToken(user.id, EmailLinkPurpose.VerifyEmail).map(live => Some(if (live) "link_pending" else "no_link"))

  /** Sign-up: issue the link (awaited, so the response state is right) and start the send WITHOUT awaiting it. Never fails. */
  def startOnRegister(user: User): Future[Unit] =
    delivery match {
      case None => Future.successful(())
      case Some(d) =>
        InFlightJobs.track(issue(user.id).map {
          case Right((raw, hash, email)) =>
            InFlightJobs.track(deliver(d, user.id, email, raw, hash)).failed.foreach(e => log.warn("Sign-up verification send failed", e))
          case Left(_) => ()
        }.recover { case NonFatal(e) => log.warn("Sign-up verification issue failed", e) })
    }

  def send(user: AuthenticatedUser): Future[Either[VerificationSendError, Unit]] =
    userRepo.findById(user.id).flatMap {
      case None                                        => Future.successful(Left(VerificationSendError.NoSuchUser))
      case Some(u) if u.emailVerifiedAt.isDefined      => Future.successful(Left(VerificationSendError.AlreadyVerified))
      case Some(_) if delivery.isEmpty                 => Future.successful(Left(VerificationSendError.Unavailable))
      case Some(u) =>
        issue(u.id).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right((raw, hash, email)) =>
            deliver(delivery.get, u.id, email, raw, hash).map {
              case Outcome.Accepted => Right(())
              case Outcome.Rejected => Left(VerificationSendError.Rejected)
              case Outcome.Unknown  => Left(VerificationSendError.MayStillArrive)
            }
        }
    }

  private def issue(userId: UserId): Future[Either[VerificationSendError, (String, String, String)]] = {
    val raw  = EmailLinkTokens.generate()
    val hash = EmailLinkTokens.hash(raw)
    tokenRepo.issue(userId, EmailLinkPurpose.VerifyEmail, hash, Limits).map {
      case Issued(email) => Right((raw, hash, email))
      case TooSoon(wait) => Left(VerificationSendError.TooSoon(wait))
      case NoSuchUser    => Left(VerificationSendError.NoSuchUser)
    }
  }

  /** Confirms a link: verifies the account the token was issued to, once. Sends the welcome email after the commit. */
  def confirm(rawToken: String): Future[Either[VerificationConfirmError, Unit]] =
    if (rawToken.isEmpty || rawToken.length > MaxTokenLength) Future.successful(Left(VerificationConfirmError.Invalid))
    else
      tokenRepo.consumeVerifyEmail(EmailLinkTokens.hash(rawToken)).map {
        case Right(email) =>
          // The confirm is already committed: nothing after it may turn the answer into a failure.
          sendWelcome(email)
          userRepo.findByEmail(email).foreach(_.foreach(u => audit(u.id, "auth.email_verified")))
          Right(())
        case Left(ConsumeFailure.Expired) => Left(VerificationConfirmError.Expired)
        case Left(ConsumeFailure.Used)    => Left(VerificationConfirmError.Used)
        case Left(ConsumeFailure.Unknown) => Left(VerificationConfirmError.Invalid)
      }

  /** One welcome email, best effort and never retried. Also called for a newly created Google account. */
  def sendWelcome(email: String): Unit =
    delivery.foreach { d =>
      // A sender that throws synchronously, or returns a failed Future, must neither fail the caller (a confirm that already
      // committed, a Google sign-in) nor go unlogged.
      Try(d.sender.sendDetailed(Seq(email), EmailVerificationMessages.WelcomeSubject, EmailVerificationMessages.welcomeBody(d.origin))) match {
        case Failure(e) => log.warn("Welcome email was not sent", e)
        case Success(result) =>
          result.onComplete {
            case Success(Left(failure)) => log.warn(s"Welcome email was not sent: ${failure.reason}")
            case Success(Right(()))     => ()
            case Failure(e)             => log.warn("Welcome email was not sent", e)
          }
      }
    }
}

object EmailVerificationService {
  /** 60 s between links and 5 per rolling 24 h per user (a sign-up's own link counts). */
  val Limits: IssueLimits = IssueLimits(minGapSeconds = 60, max = 5, windowSeconds = 24 * 3600)
  private val MaxTokenLength = 128
  private val SentAction     = "auth.email_verification.sent"
}
