package com.helio.services.auth

/** HEL-1856: why an auth attempt was refused, independent of HTTP. The route layer maps `Unverified` to 403 and `Conflict` to
 *  409 (`OAuthRoutes`, `ServiceResponse`); services stay HTTP-agnostic. */
sealed trait AuthRefusalKind

object AuthRefusalKind {
  case object Unverified extends AuthRefusalKind
  case object Conflict   extends AuthRefusalKind
}

/** A refusal with its stable wire `code` and the user-facing `message` (pinned by the `shared-test-fixtures/auth-errors` seam). */
final case class AuthRefusal(kind: AuthRefusalKind, code: String, message: String)

object AuthRefusal {
  val GoogleEmailUnverifiedCode: String         = "GOOGLE_EMAIL_UNVERIFIED"
  val EmailRegisteredWithPasswordCode: String   = "EMAIL_REGISTERED_WITH_PASSWORD"
  val EmailRegisteredWithOtherGoogleCode: String = "EMAIL_REGISTERED_WITH_OTHER_GOOGLE"
  val EmailRegisteredWithGoogleCode: String     = "EMAIL_REGISTERED_WITH_GOOGLE"

  val GoogleEmailUnverified: AuthRefusal = AuthRefusal(
    AuthRefusalKind.Unverified,
    GoogleEmailUnverifiedCode,
    "Your Google account's email address is not verified. Verify it with Google, then try again."
  )
  val EmailRegisteredWithPassword: AuthRefusal = AuthRefusal(
    AuthRefusalKind.Conflict,
    EmailRegisteredWithPasswordCode,
    "An account with this email already exists. Sign in with your email and password."
  )
  val EmailRegisteredWithOtherGoogle: AuthRefusal = AuthRefusal(
    AuthRefusalKind.Conflict,
    EmailRegisteredWithOtherGoogleCode,
    "This email is already used by a different Google account. Sign in with the Google account you used before."
  )
  val EmailRegisteredWithGoogle: AuthRefusal = AuthRefusal(
    AuthRefusalKind.Conflict,
    EmailRegisteredWithGoogleCode,
    "This email is registered with Google sign-in. Continue with Google to sign in."
  )
}
