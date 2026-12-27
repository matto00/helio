package com.helio.logging

import ch.qos.logback.classic.spi.LoggingEvent
import ch.qos.logback.classic.{Level, LoggerContext}
import ch.qos.logback.core.spi.FilterReply
import org.apache.pekko.http.scaladsl.model.{ErrorInfo, IllegalResponseException}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.w3c.dom.Element

import javax.xml.parsers.DocumentBuilderFactory

/** HEL-595: what the filter drops and what it lets through; `OutboundHeadersNotQuotedSpec` checks it on Pekko's real events through the plain
 *  appender. The `json` appender is never selected in the test JVM, so its wiring is asserted on the file. */
class UnreadableReplyFilterSpec extends AnyWordSpec with Matchers {

  private val stage = "Error in stage [org.apache.pekko.http.impl.engine.client.OutgoingConnectionBlueprint$PrepareResponse$$anon$3]: x"
  private val pekko = "org.apache.pekko.actor.RepointableActorRef"

  private val unreadable = new IllegalResponseException(new ErrorInfo("x", "y"))
  private val filter     = new UnreadableReplyFilter

  private def decide(logger: String, message: String, thrown: Throwable = null): FilterReply = {
    val log = new LoggerContext().getLogger(logger)
    filter.decide(new LoggingEvent(classOf[UnreadableReplyFilterSpec].getName, log, Level.ERROR, message, thrown, null))
  }

  "UnreadableReplyFilter" should {
    "drop a Pekko event for a reply that cannot be read, with or without its exception" in {
      decide(pekko, stage, unreadable) shouldBe FilterReply.DENY
      decide(pekko, stage) shouldBe FilterReply.DENY
    }

    "let every other stage failure through" in {
      decide(pekko, stage, new IllegalStateException("x")) shouldBe FilterReply.NEUTRAL
      decide(pekko, "Error in stage [org.apache.pekko.stream.impl.fusing.Map]: x") shouldBe FilterReply.NEUTRAL
    }

    "let an application logger through, whatever it carries" in {
      decide("com.helio.domain.connectors.RestApiConnectorDriver", stage, unreadable) shouldBe FilterReply.NEUTRAL
      decide("com.helio.api.ApiRoutes", stage) shouldBe FilterReply.NEUTRAL
    }
  }

  "the production logback.xml" should {
    "attach the filter to both the json and the plain appender" in {
      val doc       = DocumentBuilderFactory.newInstance.newDocumentBuilder.parse(getClass.getResourceAsStream("/logback.xml"))
      val appenders = doc.getElementsByTagName("appender")
      for (name <- Seq("json", "plain")) {
        val appender = (0 until appenders.getLength).map(appenders.item(_).asInstanceOf[Element]).find(_.getAttribute("name") == name)
        withClue(s"appender $name: ") {
          appender should not be empty
          val filters = appender.get.getElementsByTagName("filter")
          (0 until filters.getLength).map(filters.item(_).asInstanceOf[Element].getAttribute("class")) should contain(
            "com.helio.logging.UnreadableReplyFilter"
          )
        }
      }
    }
  }
}
