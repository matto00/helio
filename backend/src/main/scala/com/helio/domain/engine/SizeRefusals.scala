package com.helio.domain.engine

import com.helio.domain.connectors.SnowflakeMessages

import scala.annotation.tailrec

/** HEL-2258 D6: which refused source reads mean "the source is too large to read". An explicit list, because a
 *  [[SourceReadLimitException]] also covers expired sign-ins, switched-off sources, refused TLS settings, busy pools and
 *  stored settings out of range, none of which says anything about the data's size. */
object SizeRefusals {

  private val Exact: Set[String] = Set(
    SourceReadLimits.TooManyValuesMessage,
    SourceReadLimits.HeaderColumnsMessage,
    SourceReadLimits.HeaderCellsMessage,
    SourceReadLimits.HeaderTextMessage,
    FileSourceMessages.TooWideMessage,
    FileSourceMessages.TooManyColumnsMessage,
    SnowflakeMessages.TotalMessage,
    SnowflakeMessages.ValueMessage,
    SnowflakeMessages.ReplyMessage,
    SnowflakeMessages.EarlyRowsMessage
  )

  private val Marks: Vector[String] = Vector(
    "The response is too dense to read safely",
    SourceReadLimits.BodyTooLargePrefix,
    SourceReadLimits.ObjectTooLargeMarker,
    SourceReadLimits.BigQueryTotalPrefix,
    SourceReadLimits.SqlBudgetPrefix,
    SourceReadLimits.SqlPostgresFetchPrefix,
    SourceReadLimits.SqlMysqlFetchPrefix,
    " rows are larger than the ", // MultiObjectMessages.budget
    " rows and columns come to more than " // MultiObjectMessages.cells
  )

  /** `message` as a [[SourceReadLimitException]] carries it, so possibly behind the source's name and a page or object label. */
  def isSizeMessage(message: String): Boolean =
    Exact.exists(message.endsWith) || Marks.exists(message.contains)

  /** True when `ex`, or anything on its cause chain (a joined source fails inside a step), is a size refusal. */
  @tailrec
  def in(ex: Throwable): Boolean = ex match {
    case null => false
    case limit: SourceReadLimitException => !limit.busy && isSizeMessage(limit.getMessage)
    case other if other.getCause eq other => false
    case other => in(other.getCause)
  }
}
