package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits

import scala.concurrent.duration._

/** The limits one SQL read runs under. Production always uses [[SqlReadCaps.default]], which is `SourceReadLimits`' values; a spec passes a
 *  smaller copy (an injected limit) through the driver's `caps` parameter so a refusal can be driven with a few KiB instead of 32 MiB. */
final case class SqlReadCaps(fetchRows: Int, fetchBufferBytes: Long, maxRowBytes: Long, budgetBytes: Long, deadline: FiniteDuration) {

  /** The most the driver can hold at once: one fetch batch on PostgreSQL, one row on mysql (design D4). */
  def driverReserve(dialect: String): Long = if (dialect == "mysql") maxRowBytes else fetchBufferBytes
}

object SqlReadCaps {
  val default: SqlReadCaps = SqlReadCaps(
    SourceReadLimits.SqlFetchRows, SourceReadLimits.SqlFetchBufferBytes, SourceReadLimits.SqlMaxRowBytes, SourceReadLimits.SqlReadBudgetBytes,
    SourceReadLimits.SqlReadTimeoutSeconds.seconds)
}
