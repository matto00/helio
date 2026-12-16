package com.helio.services.auth

/** HEL-1716: why `POST /api/auth/password-reset/request` did not start a request. Neither depends on any account. */
sealed trait PasswordResetRequestError
object PasswordResetRequestError {
  case object InvalidEmail extends PasswordResetRequestError
  /** This server cannot send email (decided from configuration alone, so it is the same for every address). */
  case object Unavailable extends PasswordResetRequestError {
    val message = "Password reset is unavailable on this server because it cannot send email."
  }
}

/** HEL-1716: failures of `POST /api/auth/password-reset/confirm`. No message names an address or an account. `code` is absent for a
 *  password that breaks the sign-up rules (the link stays usable; the client shows `message`). */
sealed trait PasswordResetConfirmError { def code: Option[String]; def message: String }

object PasswordResetConfirmError {
  final case class WeakPassword(message: String) extends PasswordResetConfirmError { val code: Option[String] = None }
  case object Expired extends PasswordResetConfirmError {
    val code = Some("RESET_LINK_EXPIRED"); val message = "This reset link has expired."
  }
  case object Used extends PasswordResetConfirmError {
    val code = Some("RESET_LINK_USED"); val message = "This reset link has already been used."
  }
  case object Invalid extends PasswordResetConfirmError {
    val code = Some("RESET_LINK_INVALID"); val message = "This reset link is not valid."
  }
}
