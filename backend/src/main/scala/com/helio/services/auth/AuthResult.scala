package com.helio.services.auth

import com.helio.api.protocols.auth.{AuthResponse, UserResponse}
import com.helio.domain.model.UserSession

/** Internal carrier from `AuthService` to the route layer: the wire-facing
 *  [[AuthResponse]] no longer includes the raw token (HEL-287 CodeQL #8 —
 *  the token is delivered via `Set-Cookie`, not the JSON body), but the
 *  route layer still needs the raw value once, to build that cookie. Never
 *  marshaled to JSON. (Moved out of `AuthService.scala` by HEL-1716 to keep that file under the size budget; unchanged.) */
final case class AuthResult(token: String, response: AuthResponse)

/** HEL-702: shared `AuthResult` constructor for [[MfaService.verifyLogin]],
 *  which mints a session independently of [[AuthService]] — `MfaService` is
 *  a collaborator OF `AuthService` (see the `mfaService` ctor param there),
 *  never the reverse, so it cannot call `AuthService`'s private
 *  `authResultOf`. Byte-identical to that private method. */
object AuthResult {
  def of(session: UserSession, user: UserResponse): AuthResult =
    AuthResult(
      token = session.token,
      response = AuthResponse(
        expiresAt = session.expiresAt.toString,
        user      = user
      )
    )
}

/** HEL-702: the outcome of a completed primary-auth attempt (password login
 *  or OAuth callback) once [[AuthService.finishLogin]] has applied the
 *  MFA gate — either a session was minted as today, or a pending challenge
 *  was created and the caller must complete `POST /api/auth/mfa/verify`
 *  before one exists (`mfa-login-gate` spec). */
sealed trait LoginOutcome

object LoginOutcome {
  final case class SessionEstablished(result: AuthResult) extends LoginOutcome
  final case class MfaRequired(challengeToken: String) extends LoginOutcome
}
