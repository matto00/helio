package com.helio.testsupport

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Level, Logger => LogbackLogger}
import ch.qos.logback.core.read.ListAppender
import org.slf4j.{Logger, LoggerFactory}

import scala.jdk.CollectionConverters._

/** HEL-2215 task 4.1: everything any logger writes while `body` runs, at every level, with the throwable's message and its causes' messages appended to
 *  the line (a stack trace prints them), so a spec can assert that a marker string appears in none of it. */
object RootLogCapture {

  def during[T](body: => T, level: Level = Level.ALL): (T, Vector[String]) = {
    val root     = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
    val before   = root.getLevel
    val appender = new ListAppender[ILoggingEvent]
    appender.start()
    root.setLevel(level)
    root.addAppender(appender)
    try {
      val result = body
      (result, lines(appender))
    } finally { root.detachAppender(appender); root.setLevel(before) }
  }

  /** The lines captured so far by `appender`, with each throwable chain's messages. */
  def lines(appender: ListAppender[ILoggingEvent]): Vector[String] =
    appender.list.asScala.toVector.map { e =>
      val proxy = Option(e.getThrowableProxy)
      val chain = Iterator.iterate(proxy)(_.flatMap(p => Option(p.getCause))).takeWhile(_.isDefined).flatten.map(_.getMessage).mkString(" | ")
      e.getFormattedMessage + (if (chain.nonEmpty) " [" + chain + "]" else "")
    }
}
