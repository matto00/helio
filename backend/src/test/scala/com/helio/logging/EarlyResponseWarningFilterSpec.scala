package com.helio.logging

import ch.qos.logback.classic.{Level, Logger, LoggerContext}
import ch.qos.logback.classic.spi.LoggingEvent
import ch.qos.logback.core.spi.FilterReply
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import org.w3c.dom.Element

import javax.xml.parsers.DocumentBuilderFactory

/** HEL-1859 CR1: the filter drops exactly Pekko's early-response WARN and nothing else, and the production `logback.xml`
 *  wires it into BOTH appenders (the `json` one is never selected in the test JVM, so its wiring is asserted on the file). */
class EarlyResponseWarningFilterSpec extends AnyWordSpec with Matchers {

  private val Early =
    "Sending an 2xx 'early' response before end of request for http://h/api/csp-reports?t=SECRET received... Note that the connection will be closed"

  private def event(logger: String, message: String, level: Level = Level.WARN): LoggingEvent = {
    val ctx = new LoggerContext
    val log: Logger = ctx.getLogger(logger)
    new LoggingEvent(classOf[EarlyResponseWarningFilterSpec].getName, log, level, message, null, null)
  }

  private val pekkoLogger = "org.apache.pekko.actor.ActorSystemImpl"
  private val filter      = new EarlyResponseWarningFilter

  "EarlyResponseWarningFilter" should {
    "drop exactly the early-response line of a Pekko logger" in {
      filter.decide(event(pekkoLogger, Early)) shouldBe FilterReply.DENY
    }

    "let another WARN of the SAME Pekko logger through" in {
      filter.decide(event(pekkoLogger, "Illegal header: something else")) shouldBe FilterReply.NEUTRAL
      filter.decide(event(pekkoLogger, "Sending an 4xx response before end of request")) shouldBe FilterReply.NEUTRAL
    }

    "let the same words from an application logger through" in {
      filter.decide(event("com.helio.api.ApiRoutes", Early)) shouldBe FilterReply.NEUTRAL
    }
  }

  "the production logback.xml" should {
    "attach the filter to both the json and the plain appender" in {
      val resource = getClass.getResourceAsStream("/logback.xml")
      resource should not be null
      val doc       = DocumentBuilderFactory.newInstance.newDocumentBuilder.parse(resource)
      val appenders = doc.getElementsByTagName("appender")
      for (name <- Seq("json", "plain")) {
        val appender = (0 until appenders.getLength).map(appenders.item(_).asInstanceOf[Element]).find(_.getAttribute("name") == name)
        withClue(s"appender $name: ") {
          appender should not be empty
          val filters = appender.get.getElementsByTagName("filter")
          (0 until filters.getLength).map(filters.item(_).asInstanceOf[Element].getAttribute("class")) should contain(
            "com.helio.logging.EarlyResponseWarningFilter"
          )
        }
      }
    }
  }
}
