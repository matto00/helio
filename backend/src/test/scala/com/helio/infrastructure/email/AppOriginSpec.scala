package com.helio.infrastructure.email

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Level, Logger => LogbackLogger}
import ch.qos.logback.core.read.ListAppender
import com.helio.api.protocols.auth.EmailVerificationConfirmRequest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.{Logger, LoggerFactory}

import scala.jdk.CollectionConverters._

/** HEL-1715: what `HELIO_APP_URL` may be, the WARN that names it when it is missing or invalid, and the confirm request's redaction. */
class AppOriginSpec extends AnyWordSpec with Matchers {

  "AppOrigin.parse" should {
    "accept an https origin, a trailing slash, an explicit port and localhost over http" in {
      AppOrigin.parse("https://helioapp.dev").map(_.value) shouldBe Right("https://helioapp.dev")
      AppOrigin.parse("https://HelioApp.dev/").map(_.value) shouldBe Right("https://helioapp.dev")
      AppOrigin.parse("https://app.helio.test:8443").map(_.value) shouldBe Right("https://app.helio.test:8443")
      AppOrigin.parse("http://localhost:5173").map(_.value) shouldBe Right("http://localhost:5173")
    }

    "refuse a path, a query, a fragment and user info" in {
      Seq("https://helioapp.dev/app", "https://helioapp.dev?x=1", "https://helioapp.dev/#frag", "https://user:pw@helioapp.dev").foreach { raw =>
        withClue(raw)(AppOrigin.parse(raw).isLeft shouldBe true)
      }
    }

    "refuse http on a host that is not localhost, and a value that is not a URL" in {
      AppOrigin.parse("http://helioapp.dev").isLeft shouldBe true
      AppOrigin.parse("http://evil.example").isLeft shouldBe true
      AppOrigin.parse("not a url").isLeft shouldBe true
      AppOrigin.parse("helioapp.dev").isLeft shouldBe true
    }
  }

  "AppOrigin.fromValue" should {
    def warnings(f: => Unit): Seq[String] = {
      val appender = new ListAppender[ILoggingEvent]()
      appender.start()
      val root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
      root.addAppender(appender)
      try { f; appender.list.asScala.filter(_.getLevel == Level.WARN).map(_.getFormattedMessage).toSeq }
      finally root.detachAppender(appender)
    }

    "log one WARN naming HELIO_APP_URL when it is missing" in {
      val out = warnings { AppOrigin.fromValue(None) shouldBe None }
      out should have size 1
      out.head should include("HELIO_APP_URL")
    }

    "log one WARN naming HELIO_APP_URL when it is blank or invalid, and none when it is valid" in {
      warnings { AppOrigin.fromValue(Some("   ")) shouldBe None } should have size 1
      val invalid = warnings { AppOrigin.fromValue(Some("http://evil.example")) shouldBe None }
      invalid should have size 1
      invalid.head should include("HELIO_APP_URL")
      warnings { AppOrigin.fromValue(Some("https://helioapp.dev")).map(_.value) shouldBe Some("https://helioapp.dev") } shouldBe empty
    }
  }

  "EmailVerificationConfirmRequest" should {
    "never print its token" in {
      val secret = "raw-token-value-" + ("Z" * 30)
      EmailVerificationConfirmRequest(secret).toString should not include secret
      s"${EmailVerificationConfirmRequest(secret)}" should include("<redacted>")
    }
  }
}
