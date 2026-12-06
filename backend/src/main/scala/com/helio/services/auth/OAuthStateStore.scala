package com.helio.services.auth

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import scala.concurrent.Future

/** A freshly issued OAuth state: the value that travels in the consent URL, the secret nonce for the binding cookie
 *  (only its hash is stored), and the PKCE verifier (stored server-side, sent on the code exchange). HEL-1857. */
final case class IssuedOAuthState(state: String, bindingNonce: String, codeVerifier: String) {
  /** PKCE S256 challenge for the consent URL: unpadded base64url of the SHA-256 of the verifier. */
  def codeChallenge: String = OAuthStateStore.s256Challenge(codeVerifier)

  // The nonce and verifier are secrets; keep them out of any accidental log line.
  override def toString: String = "IssuedOAuthState(<redacted>)"
}

/** HEL-1019: collaborator interface for OAuth CSRF state issuance/validation, injected into
 *  [[AuthService]] rather than living in a JVM-wide singleton. This is the seam that makes a
 *  cross-process round-trip test possible at all — two independently constructed
 *  [[OAuthStateRepository]]s (see `com.helio.infrastructure.persistence.auth`) backed by the same
 *  Postgres database share NO in-memory state, unlike the pre-HEL-1019 `object AuthService`
 *  companion map, which made two `new AuthService(...)` instances share one store. */
trait OAuthStateStore {

  /** Issues a new state value, valid for [[OAuthStateStore.TtlSeconds]], with its binding nonce and PKCE verifier. */
  def issue(): Future[IssuedOAuthState]

  /** HEL-1857: atomically validates and consumes `state` for the browser that holds `bindingNonce`. Returns the PKCE
   *  verifier iff `state` was issued, has not expired, has not already been consumed, and `bindingNonce` is the one it
   *  was issued with; otherwise `None`. A wrong nonce consumes nothing, so it cannot burn the legitimate browser's state. */
  def validateAndConsume(state: String, bindingNonce: String): Future[Option[String]]
}

object OAuthStateStore {

  /** 5-minute TTL, unchanged from the pre-HEL-1019 in-memory store
   *  (`AuthService.CsrfStateTtlSeconds`). */
  val TtlSeconds: Long = 300L

  /** `BASE64URL(SHA-256(verifier))` without padding (RFC 7636 section 4.2). */
  def s256Challenge(verifier: String): String =
    Base64.getUrlEncoder.withoutPadding.encodeToString(
      MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII))
    )
}
