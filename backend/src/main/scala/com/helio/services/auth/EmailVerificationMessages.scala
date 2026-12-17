package com.helio.services.auth

import com.helio.infrastructure.email.AppOrigin

/** HEL-1715: the mail bodies. Fixed text plus links built from the configured origin ONLY: no display name, address or any other
 *  user-supplied text, because anyone can sign up with a stranger's address. (Do not copy `BetaAccessService.requestBody`, which
 *  interpolates the display name.) */
object EmailVerificationMessages {

  val VerifySubject  = "Verify your email address for Helio"
  val WelcomeSubject = "Welcome to Helio"

  def verifyBody(origin: AppOrigin, rawToken: String): String =
    s"""Someone used this email address to create a Helio account.
       |
       |To confirm the address is yours, open this link and press the Verify button. It works once and expires in 24 hours:
       |
       |${origin.url("/verify-email", Some(s"token=$rawToken"))}
       |
       |If you did not sign up for Helio, ignore this message and nothing will happen.
       |""".stripMargin

  /** HEL-1716 D2: sent instead of a reset link when a reset was requested for an UNVERIFIED password account. Fixed text only. */
  def verifyBodyForPasswordReset(origin: AppOrigin, rawToken: String): String =
    s"""Someone asked to reset the password of the Helio account for this email address.
       |
       |The address has to be confirmed before the password can be reset. Open this link and press the Verify button. It works once and expires in 24 hours:
       |
       |${origin.url("/verify-email", Some(s"token=$rawToken"))}
       |
       |After that, ask for the password reset again and Helio will send the reset link.
       |
       |If you did not sign up for Helio or did not ask for this, ignore this message and nothing will happen.
       |""".stripMargin

  def welcomeBody(origin: AppOrigin): String =
    s"""Your email address is verified and your Helio account is ready.
       |
       |Open Helio: ${origin.url("/home")}
       |""".stripMargin
}
