package com.helio.services.auth

/** HEL-1856: why an auth attempt was refused, independent of HTTP. The route layer maps `Unverified` to 403 and `Conflict` to
 *  409 (`OAuthRoutes`, `ServiceResponse`); services stay HTTP-agnostic. */
sealed trait AuthRefusalKind

object AuthRefusalKind {
  case object Unverified extends AuthRefusalKind
  case object Conflict   extends AuthRefusalKind
  /** HEL-2216: a feature flag is off for the caller; the route layer maps it to 403. */
  case object FeatureOff extends AuthRefusalKind
  /** HEL-2275: this server lacks a setting the request needs; the route layer maps it to 503. */
  case object NotSetUp extends AuthRefusalKind
}

/** A refusal with its stable wire `code` and the user-facing `message` (pinned by the `shared-test-fixtures/auth-errors` seam). */
final case class AuthRefusal(kind: AuthRefusalKind, code: String, message: String)

object AuthRefusal {
  val GoogleEmailUnverifiedCode: String         = "GOOGLE_EMAIL_UNVERIFIED"
  val EmailRegisteredWithPasswordCode: String   = "EMAIL_REGISTERED_WITH_PASSWORD"
  val EmailRegisteredWithOtherGoogleCode: String = "EMAIL_REGISTERED_WITH_OTHER_GOOGLE"
  val EmailRegisteredWithGoogleCode: String     = "EMAIL_REGISTERED_WITH_GOOGLE"

  val FeatureOffCode: String                    = "FEATURE_OFF"

  /** HEL-2216: the refusal of a Google Sheets route or write while its flag is off for the caller. Contract: `FEATURE_OFF` in
   *  `schemas/auth/auth-error-response.schema.json`; the body is pinned by `shared-test-fixtures/feature-flags/sheets-feature-off.json`. */
  val GoogleSheetsOff: AuthRefusal = AuthRefusal(
    AuthRefusalKind.FeatureOff,
    FeatureOffCode,
    "Google Sheets is not available for your account"
  )

  /** HEL-564: the refusal of a `gcs` source create, infer, test or config edit while `gcsSource` is off for the caller. */
  val GcsSourceOff: AuthRefusal = AuthRefusal(
    AuthRefusalKind.FeatureOff,
    FeatureOffCode,
    "Google Cloud Storage is not available for your account"
  )

  /** HEL-2252: the refusal of a `bigquery` source create, infer, test or config edit while `bigquerySource` is off for the caller. */
  val BigQuerySourceOff: AuthRefusal = AuthRefusal(
    AuthRefusalKind.FeatureOff,
    FeatureOffCode,
    "Google BigQuery is not available for your account"
  )

  /** HEL-568: the refusal of an `s3` source create, infer, test or config edit while `s3Source` is off for the caller. */
  val S3SourceOff: AuthRefusal = AuthRefusal(
    AuthRefusalKind.FeatureOff,
    FeatureOffCode,
    "Amazon S3 is not available for your account"
  )

  /** HEL-542: the refusal of a `snowflake` source create, infer, test or config edit while `snowflakeSource` is off for the caller. */
  val SnowflakeSourceOff: AuthRefusal = AuthRefusal(
    AuthRefusalKind.FeatureOff,
    FeatureOffCode,
    "Snowflake is not available for your account"
  )

  /** HEL-604: the refusal of a `webhook` source create or ingest-token creation while `webhookSource` is off for the caller. */
  val WebhookSourceOff: AuthRefusal = AuthRefusal(
    AuthRefusalKind.FeatureOff,
    FeatureOffCode,
    "Incoming webhook sources are not available for your account"
  )

  /** HEL-2257: the refusal of a Twitch connect, create, infer, test or config edit while `twitchSource` is off for the caller. */
  val TwitchSourceOff: AuthRefusal = AuthRefusal(
    AuthRefusalKind.FeatureOff,
    FeatureOffCode,
    "Twitch is not available for your account"
  )

  /** HEL-2275 D2: creating, preparing or starting a sign-in Connector on a server without its public addresses. */
  val SignInUnavailable: AuthRefusal = AuthRefusal(
    AuthRefusalKind.NotSetUp,
    "SIGN_IN_UNAVAILABLE",
    "Signing in to a provider is not set up on this server. The server needs HELIO_API_URL and HELIO_APP_URL."
  )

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

  /** HEL-562 D4: a Google sign-in whose account asked to be deleted before a session could be made. */
  val SignInInterrupted: AuthRefusal = AuthRefusal(
    AuthRefusalKind.Conflict,
    "SIGN_IN_INTERRUPTED",
    "Sign-in did not finish. Try again."
  )
}
