package com.helio.api.http

import org.apache.pekko.http.scaladsl.model.headers.HttpCookie
import com.helio.services.auth.OAuthStateStore

/** HEL-1857: the cookie that binds a Google OAuth `state` to the browser that started the flow.
 *
 *  It is set on the response to `POST /api/auth/google/start` (or the legacy `GET /api/auth/google`) and presented on the
 *  callback, which consumes a state only for the browser holding the matching nonce. `Secure` and `SameSite` come from the
 *  same [[CookieConfig]] as [[SessionCookies]]: the cookie is set on a response to, and sent on, the SPA's credentialed
 *  requests, which in the cross-site production deployment only a `SameSite=None; Secure` cookie survives (design.md D4).
 *  `Path` covers the start, legacy kickoff and callback routes and nothing else. */
object OAuthBindingCookie {

  val Name: String = "helio_oauth_binding"

  val Path: String = "/api/auth/google"

  /** Sets the nonce for the state's lifetime ([[OAuthStateStore.TtlSeconds]]). */
  def issue(nonce: String, config: CookieConfig): HttpCookie =
    base(nonce, config).withMaxAge(OAuthStateStore.TtlSeconds)

  /** Expires the cookie with the same Path, `Secure` and `SameSite` it was set with, so the browser matches it. */
  def clear(config: CookieConfig): HttpCookie =
    base("", config).withMaxAge(0)

  private def base(value: String, config: CookieConfig): HttpCookie =
    HttpCookie(Name, value)
      .withPath(Path)
      .withHttpOnly(true)
      .withSecure(config.secure)
      .withSameSite(config.sameSite)
}
