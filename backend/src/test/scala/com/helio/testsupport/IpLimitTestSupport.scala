package com.helio.testsupport

import com.helio.domain.util.Clock
import com.helio.services.ratelimit.TopologyLog

import java.time.{Duration, Instant}
import scala.collection.mutable.ListBuffer

/** HEL-837 test seams: a clock a spec moves by hand and a log sink that records every line with its level. */
final class MutableClock(start: Instant = Instant.parse("2026-12-15T10:00:00Z")) extends Clock {
  @volatile private var current: Instant = start
  override def now(): Instant = current
  def advance(by: Duration): Unit = current = current.plus(by)
}

final class CapturingLog extends TopologyLog {
  final case class Line(level: String, text: String)
  private val buffer = ListBuffer.empty[Line]

  override def info(message: String): Unit = record("INFO", message)
  override def warn(message: String): Unit = record("WARN", message)
  override def error(message: String): Unit = record("ERROR", message)

  private def record(level: String, message: String): Unit = synchronized { buffer += Line(level, message); () }

  def lines: Vector[Line] = synchronized(buffer.toVector)
  def at(level: String): Vector[String] = lines.filter(_.level == level).map(_.text)
  def clear(): Unit = synchronized(buffer.clear())
}
