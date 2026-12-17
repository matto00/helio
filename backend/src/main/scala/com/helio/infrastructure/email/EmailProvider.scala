package com.helio.infrastructure.email

import org.apache.pekko.actor.typed.ActorSystem
import org.slf4j.LoggerFactory

/** HEL-1715: a sender plus the public origin. Links in mail are built only from `origin`. */
final case class EmailLinkDelivery(sender: EmailSender, origin: AppOrigin)

/** What the process can do by email: `sender` (needs `RESEND_API_KEY` + `HELIO_EMAIL_FROM`; the beta-request mail needs only this)
 *  and `appOrigin` (`HELIO_APP_URL`). Verification and welcome mail need both ([[delivery]]); otherwise they are unavailable.
 *  `ApiRoutes` takes one, so specs pass a recording sender and never send real mail. */
final case class EmailProvider(sender: Option[EmailSender], appOrigin: Option[AppOrigin]) {
  def delivery: Option[EmailLinkDelivery] =
    for { s <- sender; o <- appOrigin } yield EmailLinkDelivery(s, o)
}

object EmailProvider {
  private val log = LoggerFactory.getLogger(getClass)

  def fromEnv()(implicit system: ActorSystem[_]): EmailProvider = {
    val sender = EmailConfig.fromEnv() match {
      case Left(reason) =>
        log.warn(s"Outbound email is unconfigured ($reason): POST /api/beta-access/request will return 503 and verification, welcome and password reset email are unavailable")
        None
      case Right(config) => Some(new HttpResendEmailSender(config))
    }
    EmailProvider(sender, AppOrigin.fromEnv())
  }
}
