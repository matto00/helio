package com.helio.services.auth

import com.helio.infrastructure.email.AppOrigin

/** HEL-1716: the password-reset mail bodies. Fixed text plus links built from the configured origin ONLY: no display name, address
 *  or other user-supplied text, because anyone can request a reset for a stranger's address. */
object PasswordResetMessages {

  val ResetSubject   = "Reset your Helio password"
  val GoogleSubject  = "Sign in to Helio with Google"
  val NoticeSubject  = "Your Helio password was changed"

  def resetBody(origin: AppOrigin, rawToken: String): String =
    s"""Someone asked to reset the password of the Helio account for this email address.
       |
       |To choose a new password, open this link. It works once and expires in 1 hour:
       |
       |${origin.url("/reset-password", Some(s"token=$rawToken"))}
       |
       |If you did not ask for this, ignore this message: your password stays as it is.
       |""".stripMargin

  def googleBody(origin: AppOrigin): String =
    s"""Someone asked to reset a password for the Helio account with this email address.
       |
       |This account signs in with Google and has no password, so there is nothing to reset. To sign in, open Helio and choose "Continue with Google":
       |
       |${origin.url("/login")}
       |
       |If you did not ask for this, ignore this message.
       |""".stripMargin

  def noticeBody(origin: AppOrigin): String =
    s"""The password of your Helio account was just changed. Every browser that was signed in was signed out, and every access token and connected app (such as an MCP connection) was disconnected. Set them up again when you need them.
       |
       |Every webhook ingest token was revoked too: deliveries to a webhook source are refused with 401 until you create a new token on the source's page and give it to the sender.
       |
       |Every webhook signing secret (GitHub, Stripe) was deleted as well: create or paste it again on the source's page, and give a new GitHub secret to GitHub.
       |
       |Share links for your dashboards were not changed and keep working. If you shared a dashboard by link, you can review those links in Helio.
       |
       |If this was not you, reset your password again right away:
       |
       |${origin.url("/forgot-password")}
       |
       |Then review the share links of your dashboards in Helio.
       |""".stripMargin
}
