package com.helio.api

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Logger => LogbackLogger}
import ch.qos.logback.core.read.ListAppender
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import spray.json._

import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._

/** HEL-2281: an access token cannot weaken `tlsMode` on a SQL source that keeps its password; everything else it did still works. */
class SqlTlsTokenEditRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with SqlTlsTokenEditSupport {

  private val Off = """{"config":{"tlsMode":"insecure"}}"""

  "a token turning verification off on a verify source that keeps its password" should {
    "be 403 with the sentence, and leave the whole row as it was" in {
      val id     = seedSql(Some("verify"))
      val before = row(id)
      val (status, body) = patch(id, Off, asToken(token))
      status shouldBe StatusCodes.Forbidden
      messageOf(body) shouldBe TurnOffRefusal
      row(id) shouldBe before
    }

    "apply none of the rest of the request, write no audit row and not contact the source" in {
      val id     = seedSql(Some("verify"))
      val before = row(id)
      val calls  = contacts.get
      Seq(
        """{"name":"other","config":{"tlsMode":"insecure"}}""",
        """{"config":{"tlsMode":"insecure","rowCap":2000}}""",
        """{"config":{"tlsMode":"insecure","query":"SELECT 2"}}""",
        // HEL-2279: a sync setting takes the path that connects before it writes; the token rule comes first there too.
        """{"config":{"tlsMode":"insecure","syncMode":"incremental","cursorColumn":"id"}}""",
        """{"config":{"tlsMode":"insecure","syncMode":"incremental","cursorColumn":"id","query":"SELECT 2"},"clearStoredRows":true}"""
      ).foreach { req =>
        patch(id, req, asToken(token))._1 shouldBe StatusCodes.Forbidden
        row(id) shouldBe before
      }
      contacts.get shouldBe calls
      // The controls: a re-reading edit does reach the listener, and an accepted edit does write an audit row.
      val other = seedSql(Some("verify"))
      patch(other, """{"config":{"query":"SELECT 2"}}""", asSession(sessionA))._1 shouldBe StatusCodes.OK
      contacts.get should be > calls
      val deadline = System.nanoTime() + 10.seconds.toNanos
      while (auditRows(other) == 0 && System.nanoTime() < deadline) Thread.sleep(20)
      auditRows(other) shouldBe 1
      auditRows(id) shouldBe 0
    }

    "carry no password in the body or in any log line" in {
      val root     = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
      val appender = new ListAppender[ILoggingEvent]()
      appender.start()
      root.addAppender(appender)
      try {
        val id   = seedSql(Some("verify"))
        val body = patch(id, Off, asToken(token))._2
        body should include("signed-in session")
        body should not include Password
        root.warn("hel-2281 capture control")
        val lines = appender.list.asScala.toVector.map(_.getFormattedMessage)
        lines should contain("hel-2281 capture control")
        lines.filter(_.contains(Password)) shouldBe empty
      } finally { root.detachAppender(appender); () }
    }
  }

  "a signed-in session" should {
    "still turn verification off" in {
      val id = seedSql(Some("verify"))
      patch(id, Off, asSession(sessionA))._1 shouldBe StatusCodes.OK
      mode(id) shouldBe Some("insecure")
    }
  }

  "a token's other edits" should {
    "turn verification on, by value or by null" in {
      Seq("""{"config":{"tlsMode":"verify"}}""", """{"config":{"tlsMode":null}}""").foreach { req =>
        val id = seedSql(Some("insecure"))
        patch(id, req, asToken(token))._1 shouldBe StatusCodes.OK
        mode(id).getOrElse("verify") shouldBe "verify"
      }
    }

    "send an unchanged value back in either mode" in {
      Seq("verify", "insecure").foreach { m =>
        val id = seedSql(Some(m))
        patch(id, s"""{"config":{"tlsMode":"$m","rowCap":2000}}""", asToken(token))._1 shouldBe StatusCodes.OK
        mode(id) shouldBe Some(m)
        config(id).fields("rowCap") shouldBe JsNumber(2000)
      }
    }

    "edit rowCap, query and name on a verify source" in {
      val id = seedSql(Some("verify"))
      patch(id, """{"config":{"rowCap":2000}}""", asToken(token))._1 shouldBe StatusCodes.OK
      patch(id, """{"config":{"query":"SELECT 2"}}""", asToken(token))._1 shouldBe StatusCodes.OK
      patch(id, """{"name":"renamed"}""", asToken(token))._1 shouldBe StatusCodes.OK
      (name(id), config(id).fields("query"), mode(id)) shouldBe (("renamed", JsString("SELECT 2"), Some("verify")))
    }
  }

  "a row stored before tlsMode existed" should {
    "accept insecure re-sent and then verify, as V155 wrote it, and refuse the way back" in {
      val id = seedSql(Some("insecure"))
      patch(id, Off, asToken(token))._1 shouldBe StatusCodes.OK
      patch(id, """{"config":{"tlsMode":"verify"}}""", asToken(token))._1 shouldBe StatusCodes.OK
      patch(id, Off, asToken(token))._1 shouldBe StatusCodes.Forbidden
      mode(id) shouldBe Some("verify")
    }

    "be protected as verify when it has no tlsMode key" in {
      val id     = seedSql(None)
      val before = row(id)
      patch(id, Off, asToken(token))._1 shouldBe StatusCodes.Forbidden
      row(id) shouldBe before
      patch(id, """{"config":{"rowCap":2000}}""", asToken(token))._1 shouldBe StatusCodes.OK
      mode(id) shouldBe Some("verify")
    }
  }

  "what comes before the decision" should {
    "refuse a password and a bad rowCap as 400, and a stranger as 404" in {
      val id     = seedSql(Some("verify"))
      val before = row(id)
      val (s1, b1) = patch(id, """{"config":{"tlsMode":"insecure","password":"made-up-new"}}""", asToken(token))
      s1 shouldBe StatusCodes.BadRequest
      messageOf(b1) should include("password")
      patch(id, """{"config":{"tlsMode":"insecure","rowCap":-1}}""", asToken(token))._1 shouldBe StatusCodes.BadRequest
      val stranger = createPat(sessionB, "stranger")._2
      patch(id, Off, asToken(stranger))._1 shouldBe StatusCodes.NotFound
      patch(id, """{"name":"theirs"}""", asToken(stranger))._1 shouldBe StatusCodes.NotFound
      row(id) shouldBe before
    }

    // HEL-2279: the sync-settings edit has its own 403 (`SqlSettingsEdit`), behind the same owner-scoped read.
    "answer a stranger's sync-setting edit exactly as an absent source's" in {
      val id       = seedSql(Some("verify"))
      val before   = row(id)
      val stranger = createPat(sessionB, "stranger-sync")._2
      val body     = """{"config":{"tlsMode":"insecure","syncMode":"incremental","cursorColumn":"id"}}"""
      val theirs   = patch(id, body, asToken(stranger))
      theirs._1 shouldBe StatusCodes.NotFound
      patch(UUID.randomUUID().toString, body, asToken(stranger)) shouldBe theirs
      row(id) shouldBe before
    }

    "let a token change the mode when the stored password is empty" in {
      val id = seedSql(Some("verify"), password = "")
      patch(id, Off, asToken(token))._1 shouldBe StatusCodes.OK
      mode(id) shouldBe Some("insecure")
    }
  }

  "a patch-set rename by a token" should {
    def post(path: String, body: String): (StatusCode, JsObject) = {
      val (status, raw) = Await.result(send(HttpMethods.POST, path, body, asToken(token)), 30.seconds)
      status -> raw.parseJson.asJsObject
    }
    def rename(id: String): String = s"""{"target":{"kind":"dataSource","id":"$id"},"op":"update","patch":{"name":"by-patch-set"}}"""

    "leave the stored config byte for byte, on apply and on undo" in {
      // No tlsMode key: a write of the decoded config would add one.
      val id     = seedSql(None)
      val stored = rawConfig(id)
      val (status, applied) = post("/api/patch-sets/apply", s"""{"edits":[${rename(id)}]}""")
      status shouldBe StatusCodes.OK
      name(id) shouldBe "by-patch-set"
      rawConfig(id) shouldBe stored
      val application = applied.fields("applicationId").asInstanceOf[JsString].value
      post(s"/api/patch-sets/$application/undo", "{}")._1 shouldBe StatusCodes.OK
      name(id) shouldBe "sql-src"
      rawConfig(id) shouldBe stored
    }

    "leave it byte for byte through a rollback" in {
      val id        = seedSql(None)
      val stored    = rawConfig(id)
      val dashboard = createDashboardReturningId(sessionA, "rollback")
      // A blank dashboard name passes pre-validation and fails at apply, so the rename is rolled back.
      val failing = s"""{"target":{"kind":"dashboard","id":"$dashboard"},"op":"update","patch":{"name":""}}"""
      val (status, applied) = post("/api/patch-sets/apply", s"""{"edits":[${rename(id)},$failing]}""")
      status shouldBe StatusCodes.OK
      applied.fields.keySet should contain("failure")
      applied.fields("edits").asInstanceOf[JsArray].elements.head.asJsObject.fields("status") shouldBe JsString("rolledBack")
      name(id) shouldBe "sql-src"
      rawConfig(id) shouldBe stored
    }
  }
}
