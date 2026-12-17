package com.helio.api.routes.auth

import ch.qos.logback.classic.spi.{ILoggingEvent, IThrowableProxy}
import ch.qos.logback.classic.{Logger => LogbackLogger}
import ch.qos.logback.core.read.ListAppender
import com.helio.api._
import com.helio.testkit.{HelioRouteTest, RecordingEmailSender}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import slick.jdbc.PostgresProfile.api._

import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters._

/** HEL-1716 AC6: no log line (message or exception chain) and no audit row carries a raw token, a password, an address, an account
 *  id, or says which kind of account a request was for. */
class PasswordResetLogSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with PasswordResetRoutesSupport {

  private def captured[T](body: => T): (T, String) = {
    val root     = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
    val appender = new ListAppender[ILoggingEvent]()
    appender.start()
    root.addAppender(appender)
    try {
      val out = body
      Thread.sleep(600)
      def chain(t: IThrowableProxy): String =
        if (t == null) "" else t.getMessage + " " + t.getStackTraceElementProxyArray.map(_.getSTEAsString).mkString(" ") + chain(t.getCause)
      (out, appender.list.asScala.map(e => e.getFormattedMessage + " " + chain(e.getThrowableProxy)).mkString("\n"))
    } finally root.detachAppender(appender)
  }

  "Logs and audit rows" should {
    "carry no token, password, address or account id across requests, confirms, refusals and failing senders" in {
      resetCleanDb()
      val secrets = ArrayBuffer.empty[String]
      val password = "log-spec-new-password-77"
      val (_, logs) = captured {
        verifiedAccount("logs-known@example.test")
        register("logs-unverified@example.test"); settle()
        googleAccount("logs-google@example.test")
        secrets += userIdOf("logs-known@example.test") += userIdOf("logs-google@example.test")
        Seq[RecordingEmailSender.Behavior](RecordingEmailSender.Accept, RecordingEmailSender.Reject, RecordingEmailSender.Unknown, RecordingEmailSender.Fail, RecordingEmailSender.Throw).foreach { b =>
          sender.behavior = b
          await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - interval '2 hours'"))
          Seq("logs-known@example.test", "logs-unverified@example.test", "logs-google@example.test", "logs-nobody@example.test").foreach(requestReset(_))
          settle()
          sender.lastResetToken.foreach(secrets += _)
          sender.lastToken.foreach(secrets += _)
        }
        sender.behavior = RecordingEmailSender.Accept
        await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - interval '2 hours'"))
        requestReset("logs-known@example.test"); settle()
        val raw = sender.lastResetToken.get
        secrets += raw
        confirmReset(raw, password).status shouldBe 200
        confirmReset(raw, password).status shouldBe 400
        sender.behavior = RecordingEmailSender.Throw
        seedResetToken("logs-known@example.test", "log-spec-seeded-token-0000000000000000000000")
        secrets += "log-spec-seeded-token-0000000000000000000000"
        confirmReset("log-spec-seeded-token-0000000000000000000000", password + "x").status shouldBe 200
        sender.behavior = RecordingEmailSender.Accept
        val sneakyToken = "malformed-body-token-" + ("Q" * 30)
        secrets += sneakyToken
        Post("/api/auth/password-reset/confirm", json(s"""{"token": ["$sneakyToken"], "password": "$password""")) ~> apiRoutes ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[String] should not include sneakyToken
          responseAs[String] should not include password
        }
        Post("/api/auth/password-reset/request", json("""{"email": ["logs-known@example.test"""")) ~> apiRoutes ~> check {
          responseAs[String] should not include "logs-known"
        }
      }
      secrets ++= Seq(password, password + "x", "logs-known@example.test", "logs-unverified@example.test", "logs-google@example.test", "logs-nobody@example.test", "logs-known", "logs-google", "logs-nobody")
      secrets.toSeq.foreach(s => withClue(s"log must not contain '$s': ")(logs should not include s))
      // Two confirms succeeded above; wait for their background audit rows, or the scan below could pass over a table without them.
      awaitAuditCount(sql"SELECT count(*) FROM audit_events WHERE action = 'auth.password_reset'".as[Int].head, atLeast = 2) should be >= 2
      val audit = await(db.run(sql"SELECT coalesce(string_agg(metadata::text || action, ' '), '') FROM audit_events".as[String].head))
      secrets.filterNot(_.contains("@")).filterNot(_.startsWith("logs-")).foreach(s => audit should not include s)
    }

    "not say which kind of account a request was for: verified, unverified, Google-only and unknown addresses log the same" in {
      def lines(s: String) = s.split("\n").map(_.trim).filter(l => l.nonEmpty && !l.startsWith("at ")).toSeq
      // Every line logged while the request is handled, whatever its class: a mutation that logs the branch shows up as a difference.
      def logged(prepare: => Unit, address: String, behavior: RecordingEmailSender.Behavior): Seq[String] = {
        resetCleanDb()
        prepare
        sender.behavior = behavior
        val (_, out) = captured { requestReset(address); settle() }
        sender.behavior = RecordingEmailSender.Accept
        lines(out)
      }
      Seq[RecordingEmailSender.Behavior](RecordingEmailSender.Throw, RecordingEmailSender.Reject, RecordingEmailSender.Fail).foreach { b =>
        val verified   = logged(verifiedAccount("same-v@example.test"), "same-v@example.test", b)
        val unverified = logged({ register("same-u@example.test"); settle() }, "same-u@example.test", b)
        val google     = logged(googleAccount("same-g@example.test"), "same-g@example.test", b)
        val unknown    = logged((), "same-x@example.test", b)
        withClue(s"behavior $b: ") {
          unverified shouldBe verified
          google shouldBe verified
          unknown shouldBe verified
        }
      }
    }
  }
}
