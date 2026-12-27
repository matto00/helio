package com.helio.api.routes.twitch

import ch.qos.logback.classic.{Level, Logger => LogbackLogger}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.helio.testsupport.twitch.{Answer, FakeReply, TwitchFixture}
import org.apache.pekko.http.scaladsl.model.HttpMethods
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import slick.jdbc.PostgresProfile.api._

import scala.collection.mutable.ListBuffer
import scala.jdk.CollectionConverters._

/** HEL-2257 task 5.8: with the root logger at DEBUG, no token, code, verifier or client secret reaches a response, a stored error or a log. */
class TwitchTokenLeakSpec extends AnyWordSpec with Matchers with TwitchFixture {

  // What `LOG_LEVEL=DEBUG` does in production: Pekko's own level follows it, not only logback's.
  override def testConfigSource: String = "pekko.loglevel = DEBUG"

  "every Twitch path, successful and failing" should {
    "leak no secret value" in {
      val root     = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
      val previous = root.getLevel
      val appender = new ListAppender[ILoggingEvent]()
      appender.start()
      root.addAppender(appender)
      root.setLevel(Level.DEBUG)
      val bodies    = ListBuffer.empty[String]
      val verifiers = ListBuffer.empty[String]
      def keep(a: Answer): Answer = { bodies += (a.body + a.headers.mkString); a }
      try {
        def start() = {
          val q = startFlow()
          verifiers ++= sql(sql"SELECT code_verifier FROM twitch_grant_states".as[String])
          q("state")
        }
        fake.exchangeOverride = Some(FakeReply(400, "{\"message\":\"" + fake.ClientSecret + "\"}"))
        callback(start()) shouldBe "exchange_failed"
        fake.exchangeOverride = None
        callback(start()) shouldBe "connected"
        keep(get("/api/twitch/oauth"))
        val source = createSource()
        keep(preview(source))
        expireAccess(); keep(preview(source))
        staleValidation(); keep(preview(source))
        fake.killAccessTokens(); keep(preview(source))
        fake.apiAlways = Some(FakeReply(500, "{\"message\":\"x\"}")); keep(preview(source))
        fake.apiAlways = None
        expireAccess(); fake.refreshOverride = Some(FakeReply(403, "{}")); keep(preview(source)); fake.refreshOverride = None
        staleValidation(); fake.validateOverride = Some(FakeReply(500, "{}")); keep(preview(source)); fake.validateOverride = None
        fake.revokeAll(); expireAccess(); keep(preview(source))
        callback(start()) shouldBe "connected"
        keep(send(request(HttpMethods.DELETE, "/api/twitch/oauth")))
        Thread.sleep(300)

        val logs = appender.list.asScala.toVector.map(e => e.getFormattedMessage + Option(e.getThrowableProxy).map(_.getMessage).getOrElse(""))
        val stored = sql(sql"SELECT coalesce(error_log, '') FROM pipeline_runs".as[String]) ++
          sql(sql"SELECT row_to_json(a)::text FROM audit_events a".as[String])
        val secrets = fake.issued.asScala.toVector ++ verifiers ++ Vector(fake.ClientSecret, fake.GoodCode)
        secrets.size should be > 6
        // Positive control: the capture does see what the Twitch code logs.
        logs.exists(_.contains("Twitch refresh answered 200")) shouldBe true
        logs.exists(_.contains("Twitch exchange answered 400")) shouldBe true
        // And Slick's DEBUG statement lines, which print bound values: the verifier must not be among them.
        logs.exists(line => line.contains("PreparedStatement@") && line.contains("twitch_grant")) shouldBe true
        for (secret <- secrets; (where, texts) <- Seq("response" -> bodies.toVector, "log" -> logs, "stored" -> stored))
          withClue(s"$where holds ${secret.take(18)}: ${texts.find(_.contains(secret)).map(_.take(200))}")(texts.exists(_.contains(secret)) shouldBe false)
      } finally {
        root.setLevel(previous)
        root.detachAppender(appender)
        ()
      }
    }
  }
}
