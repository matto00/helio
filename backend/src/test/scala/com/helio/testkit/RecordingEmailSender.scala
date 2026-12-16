package com.helio.testkit

import com.helio.infrastructure.email.{EmailSendFailure, EmailSender}

import scala.concurrent.{ExecutionContext, Future, Promise}

/** HEL-1715: the only email sender any spec uses. It records every message and answers per [[RecordingEmailSender.Behavior]];
 *  it never opens a socket, so no test can send a real email. */
final class RecordingEmailSender(@volatile var behavior: RecordingEmailSender.Behavior = RecordingEmailSender.Accept) extends EmailSender {
  import RecordingEmailSender._

  @volatile private var log: Vector[Sent] = Vector.empty
  @volatile private var gate               = Promise[Either[EmailSendFailure, Unit]]()

  def sent: Vector[Sent] = log
  def reset(): Unit       = { log = Vector.empty; behavior = Accept; gate = Promise[Either[EmailSendFailure, Unit]]() }

  /** Completes every message held by [[Hold]]. */
  def release(result: Either[EmailSendFailure, Unit]): Unit = gate.trySuccess(result)

  /** The raw token in the last `/verify-email#token=` link sent, if any. */
  def lastToken: Option[String] = sent.reverseIterator.flatMap(m => TokenInLink.findFirstMatchIn(m.text).map(_.group(1))).nextOption()

  /** HEL-1716: the raw token in the last `/reset-password#token=` link sent, if any. */
  def lastResetToken: Option[String] = sent.reverseIterator.flatMap(m => ResetTokenInLink.findFirstMatchIn(m.text).map(_.group(1))).nextOption()

  override def sendDetailed(to: Seq[String], subject: String, text: String): Future[Either[EmailSendFailure, Unit]] = {
    synchronized { log = log :+ Sent(to, subject, text) }
    behavior match {
      case Accept  => Future.successful(Right(()))
      case Reject  => Future.successful(Left(EmailSendFailure.Rejected("provider said no")))
      case Unknown => Future.successful(Left(EmailSendFailure.Unknown("transport failed")))
      case Never   => Promise[Either[EmailSendFailure, Unit]]().future
      case Hold    => gate.future
      case Fail    => Future.failed(new IllegalStateException("sender future failed"))
      case Throw   => throw new IllegalStateException("sender threw synchronously")
    }
  }

  override def send(to: Seq[String], subject: String, text: String): Future[Either[String, Unit]] =
    sendDetailed(to, subject, text).map(_.left.map(_.reason))(ExecutionContext.global)
}

object RecordingEmailSender {
  final case class Sent(to: Seq[String], subject: String, text: String)

  sealed trait Behavior
  case object Accept  extends Behavior
  case object Reject  extends Behavior
  case object Unknown extends Behavior
  case object Never   extends Behavior
  case object Hold    extends Behavior
  /** The returned Future fails. */
  case object Fail    extends Behavior
  /** The call itself throws, before any Future exists. */
  case object Throw   extends Behavior

  private val TokenInLink      = """verify-email#token=([A-Za-z0-9_-]+)""".r
  private val ResetTokenInLink = """reset-password#token=([A-Za-z0-9_-]+)""".r
}
