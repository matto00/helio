package com.helio.api.protocols.auth

import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import com.helio.domain.model._
import spray.json._


final case class RegisterRequest(email: String, password: String, displayName: Option[String])
final case class LoginRequest(email: String, password: String)
/** HEL-1575: one open dashboard tab. `lastViewedAt` and `ownWriteAt` are ISO-8601 instants in server time. */
final case class DashboardTabPref(id: String, lastViewedAt: Option[String], ownWriteAt: Option[String])
/** HEL-1575: the saved tab set; `activeId` is null or one of the tab ids. */
final case class DashboardTabsPref(tabs: Vector[DashboardTabPref], activeId: Option[String])
/** HEL-1574: `contextListWidth`/`contextListCollapsed` are the shell layout; absent means never set. HEL-1572:
 *  `typeStyle`/`density`/`motion` are the appearance keys, likewise absent until set (no `motion` = follow the OS).
 *  HEL-1575: `dashboardTabs` is the saved tab set, absent until the user first opens a tab. HEL-1755: `assistantModel` is
 *  the default assistant model id, absent until set. `canvas` is the work-area canvas style
 *  (dots/plain/tonal/grain), absent until set (the client defaults to `plain`). */
final case class UserPreferences(
    accentColor: Option[String],
    zoomLevels: Map[String, Double],
    contextListWidth: Option[Int] = None,
    contextListCollapsed: Option[Boolean] = None,
    typeStyle: Option[String] = None,
    density: Option[String] = None,
    motion: Option[String] = None,
    dashboardTabs: Option[DashboardTabsPref] = None,
    assistantModel: Option[String] = None,
    canvas: Option[String] = None
)
final case class UserResponse(
    id: String,
    email: String,
    displayName: Option[String],
    createdAt: String,
    avatarUrl: Option[String] = None,
    preferences: Option[UserPreferences] = None,
    // HEL-703: rides every existing user payload (register/login/OAuth/GET /api/auth/me) via
    // fromDomain below — the frontend needs it proactively (request-access / limit-reached UI),
    // not just reactively from a 403/429 body.
    tier: String = "free",
    // HEL-1715: `verified` | `link_pending` | `no_link` | `unavailable`; absent when the server does not track it (the client
    // then shows nothing). Contract: `schemas/auth/user-email-verification.schema.json`.
    emailVerification: Option[String] = None,
    // HEL-2216: every declared feature flag, as the plain on/off answer for THIS user's tier, filled by `UserResponseAssembler` from the
    // one `FeatureFlagResolver`. Always present on a real response (a non-optional map); the app treats a missing key as off.
    // Contract: `schemas/auth/user-features.schema.json`.
    features: Map[String, Boolean] = Map.empty
)
/** HEL-1715: `200` body of `POST /api/auth/email-verification/confirm`. Contract: `schemas/auth/email-verification-confirm-response.schema.json`. */
final case class EmailVerificationConfirmResponse(status: String)
/** HEL-1715: body of `POST /api/auth/email-verification/confirm`. Contract: `schemas/auth/email-verification-confirm-request.schema.json`. */
final case class EmailVerificationConfirmRequest(token: String) {
  /** The raw single-use token is a credential: it must never reach a log line through an incidental `log.info(request)`. */
  override def toString: String = "EmailVerificationConfirmRequest(token=<redacted>)"
}
/** HEL-1716: body of `POST /api/auth/password-reset/request`. Contract: `schemas/auth/password-reset-request.schema.json`. */
final case class PasswordResetRequest(email: String)
/** HEL-1716: body of `POST /api/auth/password-reset/confirm`. Contract: `schemas/auth/password-reset-confirm-request.schema.json`. */
final case class PasswordResetConfirmRequest(token: String, password: String) {
  /** The token and the new password are credentials: neither may reach a log line through an incidental `log.info(request)`. */
  override def toString: String = "PasswordResetConfirmRequest(token=<redacted>, password=<redacted>)"
}
/** HEL-1716: `202` of the request route (`requested`) and `200` of the confirm route (`reset`). Contract: `schemas/auth/password-reset-status-response.schema.json`. */
final case class PasswordResetStatusResponse(status: String)
/** HEL-1716: `GET /api/auth/password-reset/availability`. Contract: `schemas/auth/password-reset-availability-response.schema.json`. */
final case class PasswordResetAvailabilityResponse(available: Boolean)
// HEL-287 CodeQL #8: the session token is no longer echoed in the JSON body
// (it is delivered via `Set-Cookie` only — see AuthService.AuthResult, which
// carries the raw token internally from AuthService to the route layer so
// the route can build the cookie without widening this wire type).
final case class AuthResponse(expiresAt: String, user: UserResponse)
/** `emailVerified` is Google's `email_verified` claim (HEL-1852); missing or non-true means unverified. */
final case class GoogleProfile(sub: String, email: Option[String], name: Option[String], picture: Option[String], emailVerified: Boolean = false)
/** HEL-1856: a coded refusal from the auth surface (Google sign-in refused, or a password sign-up on a Google account's
 *  email); the client picks its message by `code`. Contract: `schemas/auth/auth-error-response.schema.json`. */
final case class AuthErrorResponse(message: String, code: String)
/** HEL-1857: the body of `POST /api/auth/google/start`. Contract: `schemas/auth/google-oauth-start-response.schema.json`. */
final case class GoogleOAuthStartResponse(authorizationUrl: String)
/** HEL-492: `GET /api/google-sheets/oauth`. `{connected: false}` or, once connected, the granted scopes and timestamps (absent
 *  fields are omitted). Never a token. Contract: `schemas/auth/google-sheets-grant-status-response.schema.json`. */
final case class GoogleSheetsGrantStatusResponse(connected: Boolean, scopes: Option[Vector[String]], grantedAt: Option[String], updatedAt: Option[String])
/** HEL-2331: `DELETE /api/google-sheets/oauth` when Google did not confirm that the access ended (`204`, with no body, when it did).
 *  Contract: `schemas/auth/google-sheets-disconnect-response.schema.json`. */
final case class GoogleSheetsDisconnectResponse(endedAtGoogle: Boolean)
/** HEL-2257: the body of `POST /api/twitch/oauth/start`. Contract: `schemas/auth/twitch-oauth-start-response.schema.json`. */
final case class TwitchOAuthStartResponse(authorizationUrl: String)
/** HEL-2257: `GET /api/twitch/oauth`. `reconnectNeeded` keeps the channel's login so the form can say which account. Absent fields are omitted;
 *  never a token. `broadcasterId` (HEL-2283) is the channel's Twitch id: a login can be renamed, so only the id says whether the connected
 *  account is the one a source reads. Contract: `schemas/auth/twitch-grant-status-response.schema.json`. */
final case class TwitchGrantStatusResponse(
    connected: Boolean,
    reconnectNeeded: Boolean,
    login: Option[String],
    scopes: Option[Vector[String]],
    connectedAt: Option[String],
    broadcasterId: Option[String]
)
final case class UserPreferencePayload(zoomLevel: Option[Double], accentColor: Option[String], dashboardId: Option[String])
final case class UpdateUserPreferenceRequest(fields: Vector[String], user: UserPreferencePayload)

object UserResponse {
  def fromDomain(user: User, preferences: Option[UserPreferences]): UserResponse =
    fromDomain(user).copy(preferences = preferences)

  def fromDomain(user: User): UserResponse =
    UserResponse(
      id          = user.id.value,
      email       = user.email,
      displayName = user.displayName,
      createdAt   = user.createdAt.toString,
      avatarUrl   = user.avatarUrl,
      tier        = UserTier.asString(user.tier)
    )
}

trait AuthProtocol extends SprayJsonSupport with DefaultJsonProtocol {
  implicit val registerRequestFormat: RootJsonFormat[RegisterRequest] = jsonFormat3(RegisterRequest.apply)
  implicit val loginRequestFormat: RootJsonFormat[LoginRequest]       = jsonFormat2(LoginRequest.apply)
  implicit val dashboardTabPrefFormat: RootJsonFormat[DashboardTabPref]   = jsonFormat3(DashboardTabPref.apply)
  implicit val dashboardTabsPrefFormat: RootJsonFormat[DashboardTabsPref] = jsonFormat2(DashboardTabsPref.apply)
  implicit val userPreferencesFormat: RootJsonFormat[UserPreferences]     = jsonFormat10(UserPreferences.apply)
  implicit val userResponseFormat: RootJsonFormat[UserResponse]       = jsonFormat9(UserResponse.apply)
  implicit val emailVerificationConfirmResponseFormat: RootJsonFormat[EmailVerificationConfirmResponse] = jsonFormat1(EmailVerificationConfirmResponse.apply)
  implicit val emailVerificationConfirmRequestFormat: RootJsonFormat[EmailVerificationConfirmRequest]   = jsonFormat1(EmailVerificationConfirmRequest.apply)
  implicit val passwordResetRequestFormat: RootJsonFormat[PasswordResetRequest]                       = jsonFormat1(PasswordResetRequest.apply)
  implicit val passwordResetConfirmRequestFormat: RootJsonFormat[PasswordResetConfirmRequest]         = jsonFormat2(PasswordResetConfirmRequest.apply)
  implicit val passwordResetStatusResponseFormat: RootJsonFormat[PasswordResetStatusResponse]         = jsonFormat1(PasswordResetStatusResponse.apply)
  implicit val passwordResetAvailabilityFormat: RootJsonFormat[PasswordResetAvailabilityResponse]     = jsonFormat1(PasswordResetAvailabilityResponse.apply)
  implicit val authResponseFormat: RootJsonFormat[AuthResponse]       = jsonFormat2(AuthResponse.apply)
  implicit val authErrorResponseFormat: RootJsonFormat[AuthErrorResponse] = jsonFormat2(AuthErrorResponse.apply)
  implicit val googleOAuthStartResponseFormat: RootJsonFormat[GoogleOAuthStartResponse] = jsonFormat1(GoogleOAuthStartResponse.apply)
  implicit val googleSheetsGrantStatusResponseFormat: RootJsonFormat[GoogleSheetsGrantStatusResponse] = jsonFormat4(GoogleSheetsGrantStatusResponse.apply)
  implicit val googleSheetsDisconnectResponseFormat: RootJsonFormat[GoogleSheetsDisconnectResponse]   = jsonFormat1(GoogleSheetsDisconnectResponse.apply)

  implicit val twitchOAuthStartResponseFormat: RootJsonFormat[TwitchOAuthStartResponse] = jsonFormat1(TwitchOAuthStartResponse.apply)
  implicit val twitchGrantStatusResponseFormat: RootJsonFormat[TwitchGrantStatusResponse] = jsonFormat6(TwitchGrantStatusResponse.apply)

  // Google OAuth — read-only since we only ingest Google's userinfo payload.
  implicit val googleProfileFormat: RootJsonReader[GoogleProfile] = new RootJsonReader[GoogleProfile] {
    def read(json: JsValue): GoogleProfile = {
      val obj = json.asJsObject
      GoogleProfile(
        sub     = obj.fields("sub").convertTo[String],
        email   = obj.fields.get("email").map(_.convertTo[String]),
        name    = obj.fields.get("name").map(_.convertTo[String]),
        picture = obj.fields.get("picture").map(_.convertTo[String]),
        // Lenient by design: only boolean `true` or the string "true" count; any other shape is unverified.
        emailVerified = obj.fields.get("email_verified").exists {
          case JsBoolean(true)   => true
          case JsString("true") => true
          case _                 => false
        }
      )
    }
  }

  implicit val userPreferencePayloadFormat: RootJsonFormat[UserPreferencePayload]             = jsonFormat3(UserPreferencePayload.apply)
  implicit val updateUserPreferenceRequestFormat: RootJsonFormat[UpdateUserPreferenceRequest] = jsonFormat2(UpdateUserPreferenceRequest.apply)
}
