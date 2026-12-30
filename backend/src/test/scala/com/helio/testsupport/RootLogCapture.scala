package com.helio.testsupport

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Level, Logger => LogbackLogger}
import ch.qos.logback.core.AppenderBase
import org.slf4j.{Logger, LoggerFactory}

import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

/** HEL-2215 task 4.1: everything any logger writes while a capture is open, at every level by default, with the throwable's message and its causes'
 *  messages appended to the line (a stack trace prints them), so a spec can assert that a marker string appears in none of it. */
object RootLogCapture {

  /** Other threads go on logging while a capture is read, so the events are kept in a collection that allows that. */
  private final class Events extends AppenderBase[ILoggingEvent] {
    val queue = new ConcurrentLinkedQueue[ILoggingEvent]()
    override protected def append(event: ILoggingEvent): Unit = { queue.add(event); () }
  }

  /** A capture that stays open until `close`, for a spec that has to see lines written after the call that caused them. A `during` inside it
   *  restores the level it found, so this one is closed last. */
  final class Capture private[RootLogCapture] (level: Level) extends AutoCloseable {
    private val root   = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
    private val before = root.getLevel
    private val events = new Events
    private var closed = false
    events.start()
    root.setLevel(level)
    root.addAppender(events)

    /** The lines captured so far. */
    def lines: Vector[String] =
      events.queue.asScala.toVector.map { e =>
        val proxy = Option(e.getThrowableProxy)
        val chain = Iterator.iterate(proxy)(_.flatMap(p => Option(p.getCause))).takeWhile(_.isDefined).flatten.map(_.getMessage).mkString(" | ")
        e.getFormattedMessage + (if (chain.nonEmpty) " [" + chain + "]" else "")
      }

    override def close(): Unit = if (!closed) {
      closed = true
      root.detachAppender(events)
      root.setLevel(before)
    }
  }

  def open(level: Level = Level.ALL): Capture = new Capture(level)

  /** How long after its last guarded call a spec's last test still looks for a late line. A line written later than this is not seen. */
  val LateLineBound: FiniteDuration = 1500.millis

  /** Returns once [[LateLineBound]] has passed since `lastGuardedCall` (a `System.nanoTime`), so a spec with a long tail waits for nothing. */
  def awaitLateLines(lastGuardedCall: Long): Unit = {
    val left = LateLineBound.toNanos - (System.nanoTime() - lastGuardedCall)
    if (left > 0) Thread.sleep(left / 1000000L + 1)
  }

  def during[T](body: => T, level: Level = Level.ALL): (T, Vector[String]) = {
    val capture = open(level)
    try {
      val result = body
      capture.close()
      (result, capture.lines)
    } finally capture.close()
  }
}
