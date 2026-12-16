package com.helio.infrastructure.email

import scala.concurrent.{ExecutionContext, Future}

/** Why a send did not succeed (HEL-1715): `Rejected` is the provider ANSWERING with an error (the message was not sent);
 *  `Unknown` is a transport failure or timeout, so the message may still arrive. `reason` is caller-safe, never the API key. */
sealed trait EmailSendFailure { def reason: String }

object EmailSendFailure {
  final case class Rejected(reason: String) extends EmailSendFailure
  final case class Unknown(reason: String)  extends EmailSendFailure
}

/** Outbound email capability (HEL-704, design.md D6) -- mirrors `com.helio.infrastructure.ai.ClaudeTransport`'s
 *  trait-over-HTTP-implementation shape so callers/tests can inject a stub instead of ever
 *  making a real network call (`HttpResendEmailSender` is the sole production implementation).
 *
 *  `Right(())` iff the provider ACCEPTED the message; `Left(reason)` for a provider rejection or
 *  transport failure -- never thrown, never retried automatically (owner-notification-email
 *  spec's "Send outcomes are explicit" requirement). `reason` is a caller-safe message; it never
 *  contains the configured API key.
 *
 *  [[sendDetailed]] (HEL-1715) tells the two failure kinds apart; its default treats every `Left` of `send` as a rejection, so
 *  a stub that only implements `send` keeps working. */
trait EmailSender {
  def send(to: Seq[String], subject: String, text: String): Future[Either[String, Unit]]

  def sendDetailed(to: Seq[String], subject: String, text: String): Future[Either[EmailSendFailure, Unit]] =
    send(to, subject, text).map(_.left.map(EmailSendFailure.Rejected(_)))(ExecutionContext.parasitic)
}
