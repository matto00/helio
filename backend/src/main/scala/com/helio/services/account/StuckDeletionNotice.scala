package com.helio.services.account

import com.helio.domain.util.Clock
import com.helio.infrastructure.email.{EmailSendFailure, EmailSender}
import com.helio.infrastructure.persistence.account.AccountDeletionJobRepository
import com.helio.infrastructure.persistence.account.AccountDeletionJobRepository.StuckJob
import org.slf4j.LoggerFactory

import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.{Duration, Instant, ZoneOffset}
import java.util.Locale
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal
import scala.util.{Failure, Success, Try}

/** HEL-2351: tells the owner about deletions that are unfinished [[AccountDeletionService.OverdueSeconds]] after the request,
 *  one email for all that are due, each job at most once a day (the limit lives in the job row). Log lines name job ids,
 *  never a user or an address.
 *
 *  | Outcome of the send                          | Next email                              |
 *  |----------------------------------------------|-----------------------------------------|
 *  | accepted                                     | a day                                   |
 *  | refused, no sender, no owner address         | an hour: nothing was sent               |
 *  | unknown, a failed Future, a throw            | a day: it may have arrived              | */
class StuckDeletionNotice(
    jobs: AccountDeletionJobRepository,
    sender: Option[EmailSender],
    recipients: Set[String],
    clock: Clock
)(implicit ec: ExecutionContext) {

  import StuckDeletionNotice._

  private val log = LoggerFactory.getLogger(getClass)

  /** Never fails. Completes once the due jobs are claimed and the send has been started; the send and its outcome go on by
   *  themselves, so a provider that is slow or never answers holds up no deletion. */
  def sendDue(): Future[Unit] = {
    val now    = clock.now().truncatedTo(ChronoUnit.MICROS)
    val nextAt = now.plusSeconds(RepeatSeconds)
    Future.unit
      .flatMap(_ => jobs.claimNotices(now.minusSeconds(AccountDeletionService.OverdueSeconds), now, nextAt))
      .map(stuck => if (stuck.nonEmpty) { val _ = deliver(stuck, now, nextAt) })
      .recover { case NonFatal(e) =>
        log.error("Could not look for stuck account deletions to email about ({})", AccountDeletionService.describe(e))
      }
  }

  private def deliver(stuck: Seq[StuckJob], now: Instant, claimed: Instant): Future[Unit] = {
    val ids = stuck.map(_.id)
    sender match {
      case None                          => notSent(ids, claimed, "email is not set up")
      case Some(_) if recipients.isEmpty => notSent(ids, claimed, "no owner address is configured")
      case Some(s) =>
        val email = message(stuck, now)
        // Called here and not in a later task; a sender that throws is treated like a failed Future.
        Future.fromTry(Try(s.sendDetailed(recipients.toSeq.sorted, email.subject, email.text))).flatten.transformWith {
          case Success(Right(())) =>
            log.info("Email about stuck account deletion jobs {} was accepted", ids.mkString(", "))
            Future.unit
          case Success(Left(EmailSendFailure.Rejected(reason))) => notSent(ids, claimed, reason)
          case Success(Left(EmailSendFailure.Unknown(reason)))  => Future.successful(mayHaveArrived(ids, reason))
          case Failure(e)                                       => Future.successful(mayHaveArrived(ids, AccountDeletionService.describe(e)))
        }
    }
  }

  private def mayHaveArrived(ids: Seq[String], reason: String): Unit =
    log.error("Email about stuck account deletion jobs {} may not have arrived; the next one is in a day ({})", ids.mkString(", "), reason)

  private def notSent(ids: Seq[String], claimed: Instant, reason: String): Future[Unit] = {
    log.error("Email about stuck account deletion jobs {} was not sent; trying again in an hour ({})", ids.mkString(", "), reason)
    Future.unit
      .flatMap(_ => jobs.releaseNotices(ids, claimed, clock.now().plusSeconds(RetrySeconds)))
      .recover { case NonFatal(e) =>
        log.error("Could not move the next email about account deletion jobs {} ({})", ids.mkString(", "), AccountDeletionService.describe(e))
      }
  }
}

object StuckDeletionNotice {
  val RepeatSeconds: Long = 24L * 60 * 60
  val RetrySeconds: Long  = 60L * 60

  /** The privacy policy's promise, counted from the request. */
  private val PromisedDays = 30L
  private val DateFormat   = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH).withZone(ZoneOffset.UTC)

  final case class Message(subject: String, text: String)

  /** The owner-approved text. `stuck` is not empty. */
  def message(stuck: Seq[StuckJob], now: Instant): Message = {
    val one = stuck.size == 1
    val subject =
      if (one) "Helio: an account deletion is stuck" else s"Helio: ${stuck.size} account deletions are stuck"
    val opening =
      if (one) "An account deletion is not finished." else s"${stuck.size} account deletions are not finished."
    val jobs = stuck.map { job =>
      Seq(
        s"Job: ${job.id}",
        s"Stopped at step: ${job.lastStep.getOrElse("none yet")}",
        s"Waiting for: ${waited(Duration.between(job.requestedAt, now))}",
        s"Tries so far: ${job.attempts}",
        s"Must be finished by: ${DateFormat.format(job.requestedAt.plus(PromisedDays, ChronoUnit.DAYS))}"
      ).mkString("\n")
    }
    val closing = Seq(
      "Helio keeps trying. To find the cause, search the log for the job number.",
      s"You get this email once a day until the ${if (one) "deletion is" else "deletions are"} finished."
    ).mkString("\n")
    Message(subject, (opening +: jobs :+ closing).mkString("\n\n"))
  }

  /** Whole hours as days and hours, e.g. `1 day 2 hours`; a zero part is left out. */
  private def waited(since: Duration): String = {
    def count(n: Long, unit: String): Option[String] = Option.when(n > 0)(s"$n $unit${if (n == 1) "" else "s"}")
    val hours = since.toHours
    val parts = Seq(count(hours / 24, "day"), count(hours % 24, "hour")).flatten
    if (parts.isEmpty) "0 hours" else parts.mkString(" ")
  }
}
