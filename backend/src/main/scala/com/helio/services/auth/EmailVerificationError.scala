package com.helio.services.auth

/** HEL-1715: failures of `POST /api/auth/email-verification/send`. `EmailVerificationRoutes` maps each to its status and a coded
 *  body (`schemas/auth/auth-error-response.schema.json`). */
sealed trait VerificationSendError { def message: String }

object VerificationSendError {
  case object AlreadyVerified extends VerificationSendError { val message = "This email address is already verified." }
  case object Unavailable extends VerificationSendError {
    val message = "This server cannot send email right now, so the address cannot be verified here yet."
  }
  /** The gap between links is at most 60 s, so a wait above that is the daily cap and is worded as such, in minutes or hours. */
  final case class TooSoon(retryAfterSeconds: Long) extends VerificationSendError {
    def message: String =
      if (retryAfterSeconds <= TooSoon.MaxGapSeconds) s"A verification link was sent recently. Try again in $retryAfterSeconds seconds."
      else s"You have requested the most verification links allowed for now. Try again in ${TooSoon.readableWait(retryAfterSeconds)}."
  }
  object TooSoon {
    /** The longest wait the gap between two links can produce (`EmailVerificationService.Limits.minGapSeconds`). */
    val MaxGapSeconds = 60L

    def readableWait(seconds: Long): String = {
      val minutes = (seconds + 59) / 60
      if (minutes < 120) s"$minutes ${if (minutes == 1L) "minute" else "minutes"}"
      else {
        val hours = (minutes + 59) / 60
        s"$hours hours"
      }
    }
  }
  case object Rejected extends VerificationSendError { val message = "The email provider refused the message. Try again later." }
  case object MayStillArrive extends VerificationSendError {
    val message = "The email provider did not answer in time. The email may still arrive; check your inbox before asking again."
  }
  case object NoSuchUser extends VerificationSendError { val message = "Unauthorized" }
}

/** HEL-1715: failures of `POST /api/auth/email-verification/confirm`. No message names an address or an account. */
sealed trait VerificationConfirmError { def code: String; def message: String }

object VerificationConfirmError {
  case object Expired extends VerificationConfirmError {
    val code = "VERIFICATION_LINK_EXPIRED"; val message = "This verification link has expired."
  }
  case object Used extends VerificationConfirmError {
    val code = "VERIFICATION_LINK_USED"; val message = "This verification link has already been used."
  }
  case object Invalid extends VerificationConfirmError {
    val code = "VERIFICATION_LINK_INVALID"; val message = "This verification link is not valid."
  }
}
