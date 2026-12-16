package com.helio.api.routes.auth

import com.helio.api._
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpResponse}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID

/** HEL-1716: helpers shared by the password-reset route specs, over the HEL-1715 embedded-database tree. Everything goes through
 *  HTTP or plain SQL, so a spec never needs a class the implementation adds. */
trait PasswordResetRoutesSupport extends EmailVerificationRoutesSupport { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  /** What two answers must share to be indistinguishable: status, body and every header except the two the server stamps. */
  final case class Answer(status: Int, body: String, headers: Seq[(String, String)])

  protected def answerOf(r: HttpResponse, body: String): Answer =
    Answer(r.status.intValue, body, r.headers.filterNot(h => h.lowercaseName == "date" || h.lowercaseName == "server").map(h => h.lowercaseName -> h.value).sorted)

  protected def json(s: String): HttpEntity.Strict = HttpEntity(ContentTypes.`application/json`, s)

  protected def requestReset(email: String, routes: Route = apiRoutes): Answer = {
    var out: Answer = null
    Post("/api/auth/password-reset/request", json(s"""{"email":"$email"}""")) ~> routes ~> check { out = answerOf(response, responseAs[String]) }
    out
  }

  protected def confirmReset(token: String, password: String, routes: Route = apiRoutes): Answer = {
    var out: Answer = null
    Post("/api/auth/password-reset/confirm", json(s"""{"token":"$token","password":"$password"}""")) ~> routes ~> check { out = answerOf(response, responseAs[String]) }
    out
  }

  protected def login(email: String, password: String, routes: Route = apiRoutes): Answer = {
    var out: Answer = null
    Post("/api/auth/login", json(s"""{"email":"$email","password":"$password"}""")) ~> routes ~> check { out = answerOf(response, responseAs[String]) }
    out
  }

  protected def resetCleanDb(): Unit = {
    cleanDb()
    await(db.run(sqlu"TRUNCATE TABLE login_attempts"))
  }

  /** A verified password account; its sign-up mail is cleared so only what the spec triggers is recorded. */
  protected def verifiedAccount(email: String, password: String = "password123"): String = {
    val session = register(email)
    settle()
    markVerified(email)
    sender.reset()
    await(db.run(sqlu"DELETE FROM email_link_tokens"))
    session
  }

  /** A Google-only account: a google id, no password hash, verified. */
  protected def googleAccount(email: String): Unit = {
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"INSERT INTO users (id, email, created_at, google_id, email_verified_at, tier) VALUES ($id::uuid, $email, now(), ${"sub-" + id}, now(), 'free')"))
  }

  protected def seedResetToken(email: String, raw: String, expiresInSeconds: Int = 3600): Unit = {
    val hash = TokenHashing.sha256Hex(raw)
    val uid  = userIdOf(email)
    await(db.run(sqlu"""INSERT INTO email_link_tokens (token_hash, user_id, purpose, email, created_at, expires_at)
                        VALUES ($hash, $uid::uuid, 'reset_password', $email, now(), now() + make_interval(secs => ${expiresInSeconds.toDouble}::float8))"""))
  }

  protected def seedMfa(email: String, backupCode: String): Unit = {
    val uid = userIdOf(email)
    await(db.run(sqlu"INSERT INTO user_mfa (user_id, totp_secret, enabled, last_used_step, verified_at) VALUES ($uid::uuid, 'JBSWY3DPEHPK3PXP', true, 7, now())"))
    val h = TokenHashing.sha256Hex(backupCode)
    await(db.run(sqlu"INSERT INTO mfa_backup_codes (user_id, code_hash) VALUES ($uid::uuid, $h)"))
  }

  protected def sessionCount(email: String): Int =
    await(db.run(sql"SELECT count(*) FROM user_sessions WHERE user_id::text = ${userIdOf(email)}".as[Int].head))

  protected def meStatus(token: String): Int = {
    var s = 0
    Get("/api/auth/me") ~> authed(token) ~> check { s = status.intValue }
    s
  }
}
