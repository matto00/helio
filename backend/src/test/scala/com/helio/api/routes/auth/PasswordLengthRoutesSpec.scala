package com.helio.api.routes.auth

import ch.qos.logback.classic.spi.{ILoggingEvent, IThrowableProxy}
import ch.qos.logback.classic.{Logger => LogbackLogger}
import ch.qos.logback.core.read.ListAppender
import com.github.t3hnar.bcrypt._
import com.helio.api._
import com.helio.testkit.HelioRouteTest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import scala.jdk.CollectionConverters._

/** HEL-1716 D11: bcrypt ignores bytes past 72 and scala-bcrypt throws past 71 CHARACTERS with the password in the exception text.
 *  New passwords (sign-up, reset) are limited to 71 UTF-8 bytes; login refuses only a password over 71 characters, which no account
 *  can hold, and still checks one that is within 71 characters but over 71 bytes. Written red first. */
class PasswordLengthRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with PasswordResetRoutesSupport {

  private def registerStatus(email: String, password: String): Answer = {
    var out: Answer = null
    Post("/api/auth/register", json(s"""{"email":"$email","password":"$password"}""")) ~> apiRoutes ~> check { out = answerOf(response, responseAs[String]) }
    out
  }

  private def captured[T](body: => T): (T, String) = {
    val root     = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
    val appender = new ListAppender[ILoggingEvent]()
    appender.start()
    root.addAppender(appender)
    try {
      val out = body
      Thread.sleep(300)
      def chain(t: IThrowableProxy): String = if (t == null) "" else t.getMessage + " " + chain(t.getCause)
      (out, appender.list.asScala.map(e => e.getFormattedMessage + " " + chain(e.getThrowableProxy)).mkString("\n"))
    } finally root.detachAppender(appender)
  }

  "Sign-up" should {
    "refuse a 72-byte password with 400 stating the limit, create no account and log no password" in {
      resetCleanDb()
      val pw = "p" * 72
      val (out, logs) = captured(registerStatus("len-72@example.test", pw))
      out.status shouldBe 400
      out.body should include("71")
      out.body should not include pw
      logs should not include pw
      await(db.run(sql"SELECT count(*) FROM users".as[Int].head)) shouldBe 0
    }

    "refuse 40 characters that take 80 bytes, and accept exactly 71 bytes" in {
      resetCleanDb()
      registerStatus("len-80b@example.test", "é" * 40).status shouldBe 400
      registerStatus("len-71@example.test", "q" * 71).status shouldBe 201
      registerStatus("len-35@example.test", "é" * 35 + "z").status shouldBe 201 // 71 bytes
    }
  }

  "Login" should {
    "answer a password over 71 characters with the normal 401 for a known and an unknown address, and log no password" in {
      resetCleanDb()
      register("len-login@example.test")
      val pw = "L" * 72
      val ((known, unknown), logs) = captured((login("len-login@example.test", pw), login("len-nobody@example.test", pw)))
      known.status shouldBe 401
      known shouldBe unknown
      logs should not include pw
    }

    "still sign in an existing account whose password has 40 characters and 80 bytes" in {
      resetCleanDb()
      val pw   = "é" * 40
      val hash = pw.bcryptBounded(4)
      val id   = UUID.randomUUID().toString
      await(db.run(sqlu"INSERT INTO users (id, email, created_at, password_hash, tier) VALUES ($id::uuid, 'multibyte@example.test', now(), $hash, 'free')"))
      login("multibyte@example.test", pw).status shouldBe 200
      login("multibyte@example.test", "é" * 20).status shouldBe 401
    }
  }

  "Password reset" should {
    "refuse a 72-byte new password with 400 and leave the link usable" in {
      resetCleanDb()
      verifiedAccount("len-reset@example.test")
      requestReset("len-reset@example.test"); settle()
      val raw = sender.lastResetToken.get
      val out = confirmReset(raw, "r" * 72)
      out.status shouldBe 400
      out.body.parseJson.asJsObject.fields("message").convertTo[String] should include("71")
      confirmReset(raw, "é" * 36).status shouldBe 400
      confirmReset(raw, "r" * 71).status shouldBe 200
    }
  }
}
