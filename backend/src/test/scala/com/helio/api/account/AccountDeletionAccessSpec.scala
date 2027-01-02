package com.helio.api.account

import com.helio.api.http.SessionCookies
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.services.auth.LoginThrottle
import com.helio.testsupport.{AccountDeletionHarness, AuditRowAssertions}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, OAuth2BearerToken, `Set-Cookie`}
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.Future

/** HEL-562 D3/D6: who may ask for the deletion, and that every kind of access ends with the request. */
class AccountDeletionAccessSpec extends AccountDeletionHarness with AuditRowAssertions {

  private val path = "/api/account/deletion"

  private def post(session: String, body: String): HttpRequest = browser(HttpMethods.POST, path, session, Some(body))

  private def withPassword(password: String): String = s"""{"password":"$password"}"""

  private def login(email: String, password: String): HttpRequest =
    HttpRequest(HttpMethods.POST, "/api/auth/login").withEntity(json(s"""{"email":"$email","password":"$password"}"""))

  private def addToken(userId: String): String = {
    val raw  = "helio_pat_" + UUID.randomUUID().toString.replace("-", "")
    val hash = TokenHashing.sha256Hex(raw)
    run(sqlu"INSERT INTO api_tokens (id, user_id, token_hash, name) VALUES (gen_random_uuid(), $userId::uuid, $hash, 't')")
    raw
  }

  private def me(session: String): HttpRequest = browser(HttpMethods.GET, "/api/auth/me", session)

  private def enableSecondFactor(userId: String, backupCode: String): Unit = {
    val hash = TokenHashing.sha256Hex(backupCode)
    run(sqlu"INSERT INTO user_mfa (user_id, totp_secret, enabled) VALUES ($userId::uuid, 'JBSWY3DPEHPK3PXP', true)")
    run(sqlu"INSERT INTO mfa_backup_codes (user_id, code_hash) VALUES ($userId::uuid, $hash)")
    ()
  }

  private def expect(request: HttpRequest, expected: Int, code: String = ""): Unit = {
    request ~> routes ~> check {
      status.intValue shouldBe expected
      if (code.nonEmpty) responseAs[String] should include(s""""$code"""")
      ()
    }
    ()
  }

  "The account deletion request" should {

    "refuse a token, a missing CSRF header and a wrong or over-long password, changing nothing" in {
      val user  = register("refusals")
      val token = addToken(user.id)
      val bearer = Authorization(OAuth2BearerToken(token))

      expect(HttpRequest(HttpMethods.POST, path).addHeader(bearer).withEntity(json("not even json")), 403, "SESSION_REQUIRED")
      expect(HttpRequest(HttpMethods.GET, path).addHeader(bearer), 403, "SESSION_REQUIRED")
      expect(HttpRequest(HttpMethods.POST, path).addHeader(Cookie(SessionCookies.Name -> user.session)).withEntity(json(withPassword(user.password))), 403)
      expect(post(user.session, withPassword("wrong password")), 403, "CONFIRMATION_FAILED")
      expect(post(user.session, withPassword("x" * 100)), 403, "CONFIRMATION_FAILED")
      expect(post(user.session, "{}"), 403, "CONFIRMATION_FAILED")

      expect(me(user.session), 200)
      count(s"account_deletions WHERE user_id = '${user.id}'") shouldBe 0
    }

    "end every session and token at once, and free the address for a new account" in {
      val user  = register("closing")
      val token = addToken(user.id)
      var other = ""
      login(user.email, user.password) ~> routes ~> check { other = header[`Set-Cookie`].get.cookie.value }

      browser(HttpMethods.GET, path, user.session) ~> routes ~> check {
        responseAs[String] should (include(""""passwordRequired":true""") and include(""""codeRequired":false""") and not include "blocked")
      }
      post(user.session, withPassword(user.password)) ~> routes ~> check {
        status shouldBe StatusCodes.Accepted
        header[`Set-Cookie`].get.cookie.maxAge shouldBe Some(0L)
      }

      expect(me(user.session), 401)
      expect(me(other), 401)
      expect(HttpRequest(HttpMethods.GET, "/api/auth/me").addHeader(Authorization(OAuth2BearerToken(token))), 401)
      expect(login(user.email, user.password), 401)
      val blanked = text(s"SELECT email || ' ' || (password_hash IS NULL)::text || ' ' || (display_name IS NULL)::text FROM users WHERE id = '${user.id}'")
      blanked should have size 1
      blanked.head should fullyMatch regex """deleted-[0-9a-f-]{36}@deleted\.invalid true true"""
      blanked.head should not include user.id

      val again = register("closing")
      again.id should not be user.id
      expect(me(again.session), 200)
    }

    // The user's id is no secret (share dialogs ask for it), and `users.email` is unique.
    "go through although somebody registered an address made from the user's id" in {
      val user = register("taken")
      val body = s"""{"email":"deleted-${user.id}@deleted.invalid","password":"squatter password","displayName":"s"}"""
      expect(HttpRequest(HttpMethods.POST, "/api/auth/register").withEntity(json(body)), 201)

      expect(post(user.session, withPassword(user.password)), 202)
    }

    "not count a request that failed on the server toward the lockout" in {
      val user = register("unlucky")
      val key  = LoginThrottle.emailKey(user.email)
      def failures() = text(s"SELECT coalesce(sum(failure_count), 0)::text FROM login_attempts WHERE email_key = '$key'").head
      expect(post(user.session, withPassword("wrong password")), 403, "CONFIRMATION_FAILED")
      failures() shouldBe "1"

      script("""CREATE FUNCTION hel562_break() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''broken on purpose''; END';
                CREATE TRIGGER hel562_break BEFORE INSERT ON account_deletions FOR EACH ROW EXECUTE FUNCTION hel562_break()""")
      try {
        (1 to 12).foreach(_ => expect(post(user.session, withPassword(user.password)), 500))
        failures() shouldBe "1"
        expect(login(user.email, user.password), 200)
      } finally script("DROP TRIGGER hel562_break ON account_deletions; DROP FUNCTION hel562_break()")
    }

    "count failures toward the sign-in lockout, which then refuses the right password too" in {
      val user = register("locked")
      val written = auditRowsWrittenBy(superDb, 1)((1 to 10).foreach(_ => post(user.session, withPassword("wrong password")) ~> routes ~> check(())))
      post(user.session, withPassword(user.password)) ~> routes ~> check {
        status shouldBe StatusCodes.TooManyRequests
        header("Retry-After") should not be empty
      }
      // HEL-562 D17: the lockout row of a failed confirmation names the account, never its address.
      written.map(outcome) shouldBe Vector(s"auth.lockout confirmation_failed ${user.id}")
      holdNothingOfAddress(written, user.email)
    }

    "ask for a second factor as well, without using up a backup code on a wrong password" in {
      val user = register("factor")
      enableSecondFactor(user.id, "abcdef123456")

      expect(post(user.session, withPassword(user.password)), 403, "CONFIRMATION_FAILED")
      expect(post(user.session, s"""{"password":"wrong password","code":"abcdef123456"}"""), 403, "CONFIRMATION_FAILED")
      count(s"mfa_backup_codes WHERE user_id = '${user.id}' AND used_at IS NULL") shouldBe 1
      expect(post(user.session, s"""{"password":"${user.password}","code":"abcdef123456"}"""), 202)
    }

    "ask an account without a password for a sign-in of the last 10 minutes" in {
      val user = register("google")
      run(sqlu"UPDATE users SET password_hash = NULL, google_id = 'g-1' WHERE id = ${user.id}::uuid")
      run(sqlu"UPDATE user_sessions SET created_at = now() - interval '11 minutes' WHERE user_id = ${user.id}::uuid")

      expect(post(user.session, "{}"), 403, "RECENT_SIGN_IN_REQUIRED")
      run(sqlu"UPDATE user_sessions SET created_at = now() WHERE user_id = ${user.id}::uuid")
      expect(post(user.session, "{}"), 202)
    }

    "refuse the only owner, and let exactly one of two owners who ask together go" in {
      val first = register("owner-one")
      run(sqlu"UPDATE users SET tier = 'owner' WHERE id = ${first.id}::uuid")
      expect(post(first.session, withPassword(first.password)), 409, "LAST_OWNER")

      val second = register("owner-two")
      run(sqlu"UPDATE users SET tier = 'owner' WHERE id = ${second.id}::uuid")
      val blocker = superDb.source.createConnection()
      blocker.setAutoCommit(false)
      blocker.createStatement().execute("SELECT 1 FROM users WHERE tier = 'owner' FOR UPDATE")
      val answers = Vector(first, second).map { owner =>
        Future(post(owner.session, withPassword(owner.password)) ~> routes ~> check(status.intValue))
      }
      // Both requests are waiting for the owner rows before either is let through.
      awaitBlocked(2)
      blocker.commit(); blocker.close()
      answers.map(await(_)).sorted shouldBe Vector(202, 409)
    }
  }

  private def awaitBlocked(expected: Int): Unit = {
    val deadline = System.nanoTime() + 20000000000L
    while (count("pg_stat_activity WHERE wait_event_type = 'Lock'") < expected && System.nanoTime() < deadline) Thread.sleep(20)
    count("pg_stat_activity WHERE wait_event_type = 'Lock'") should be >= expected
    ()
  }
}
