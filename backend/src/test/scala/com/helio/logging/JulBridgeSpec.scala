package com.helio.logging

import java.util.logging.{ConsoleHandler, Handler, LogManager, Logger => JulLogger}

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Level, Logger => LogbackLogger}
import ch.qos.logback.core.read.ListAppender
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory

import scala.jdk.CollectionConverters._

/** HEL-2309: `java.util.logging` records (Google libraries, gRPC, the PostgreSQL driver) reach Logback, once, after
  * [[JulBridge.install]]. The root `java.util.logging` handlers are restored afterwards: they are process-wide.
  */
class JulBridgeSpec extends AnyWordSpec with Matchers {

  "JulBridge.install" should {

    "send a java.util.logging warning to Logback once, installed twice, and leave no console handler" in {
      val root                  = LogManager.getLogManager.getLogger("")
      val saved: Array[Handler] = root.getHandlers
      val name                  = "com.helio.logging.julbridgespec"
      val logbackLogger         = LoggerFactory.getLogger(name).asInstanceOf[LogbackLogger]
      val seen                  = new ListAppender[ILoggingEvent]
      seen.start()
      logbackLogger.addAppender(seen)
      try {
        // What a JVM starts with: a console handler on the root logger.
        saved.foreach(root.removeHandler)
        root.addHandler(new ConsoleHandler)

        JulBridge.install()
        JulBridge.install()
        JulLogger.getLogger(name).warning("a library warning")

        seen.list.asScala.map(e => (e.getLevel, e.getLoggerName, e.getFormattedMessage)) shouldBe
          Seq((Level.WARN, name, "a library warning"))
        root.getHandlers.collect { case h: ConsoleHandler => h } shouldBe empty
      } finally {
        logbackLogger.detachAppender(seen)
        root.getHandlers.foreach(root.removeHandler)
        saved.foreach(root.addHandler)
      }
    }
  }
}
