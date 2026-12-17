package com.helio.services.auth

import com.helio.domain.model.{AuditSource, UserId}
import com.helio.infrastructure.email.{EmailLinkDelivery, EmailSendFailure}
import com.helio.infrastructure.persistence.auth.EmailLinkTokenRepository
import com.helio.services.audit.AuditService
import org.apache.pekko.actor.Scheduler
import org.apache.pekko.pattern.after
import org.slf4j.LoggerFactory

import scala.concurrent.duration.FiniteDuration
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try
import scala.util.control.NonFatal

/** HEL-1715/HEL-1716: the one set of send rules for every emailed-link message (verification, password reset, the Google notice),
 *  used by [[EmailVerificationService]] and [[PasswordResetService]].
 *
 *  The provider ACCEPTING supersedes the user's older links of the purpose; REJECTING discards the new token (so it neither counts
 *  nor kills an earlier link that arrived); a transport failure or a missed deadline leaves the new link live and counted ("may
 *  still arrive"). A result that arrives after the deadline is still applied. Nothing here logs, audits or returns a raw token, and
 *  the one log line it can write is fixed text plus the failure class, so it can never name an address, an account or a branch. */
final class EmailLinkSending(
    tokenRepo: EmailLinkTokenRepository,
    auditService: AuditService,
    scheduler: Scheduler,
    sendDeadline: FiniteDuration
)(implicit ec: ExecutionContext) {
  import EmailLinkSending._

  private val log = LoggerFactory.getLogger(getClass)

  private def audit(userId: UserId, action: String): Unit =
    if (auditService != null) auditService.record(Some(userId), None, AuditSource.Ui, action, "user", Some(userId.value))

  /** Sends, applies the result to the token store even after the deadline, and answers the outcome (`Unknown` at the deadline).
   *  `sentAction` is audited once the provider's answer is known (not before) and never for a rejected send: a link the provider
   *  refused was not sent. An unknown outcome is audited, since the email may have gone out. `carriesLink = false` (the Google
   *  notice) skips the supersede step: its row never held a usable link. */
  def deliver(
      d: EmailLinkDelivery,
      userId: UserId,
      email: String,
      subject: String,
      body: String,
      tokenHash: String,
      sentAction: String,
      carriesLink: Boolean = true
  ): Future[Outcome] = {
    val applied: Future[Outcome] =
      Future.fromTry(Try(d.sender.sendDetailed(Seq(email), subject, body))).flatten
        .recover { case NonFatal(_) => Left(EmailSendFailure.Unknown("send failed")) }
        .flatMap {
          case Right(()) =>
            val settled = if (carriesLink) tokenRepo.confirmSent(tokenHash) else Future.unit
            settled.map { _ => audit(userId, sentAction); Outcome.Accepted: Outcome }
          case Left(_: EmailSendFailure.Rejected) => tokenRepo.discard(tokenHash).map(_ => Outcome.Rejected: Outcome)
          case Left(_: EmailSendFailure.Unknown)  => audit(userId, sentAction); Future.successful(Outcome.Unknown: Outcome)
        }
    applied.failed.foreach(e => log.warn("Applying the result of an emailed-link send failed ({})", e.getClass.getSimpleName))
    val deadline: Future[Outcome] = after(sendDeadline, scheduler)(Future.successful(Outcome.Unknown))
    Future.firstCompletedOf(Seq(applied, deadline)).recover { case NonFatal(_) => Outcome.Unknown }
  }
}

object EmailLinkSending {
  sealed trait Outcome
  object Outcome {
    case object Accepted extends Outcome
    case object Rejected extends Outcome
    case object Unknown  extends Outcome
  }
}
