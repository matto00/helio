package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits

import scala.concurrent.duration._

/** The limits one SQL read runs under. Production uses [[SqlReadCaps.default]], which is `SourceReadLimits`' values, or for the pipeline
 *  engine's reads [[SqlReadCaps.engine]], which differs only in `connectLimit`; a spec passes a smaller copy (an injected limit) through
 *  the driver's `caps` parameter so a refusal can be driven with a few KiB instead of 32 MiB. */
final case class SqlReadCaps(
    fetchRows: Int,
    fetchBufferBytes: Long,
    maxRowBytes: Long,
    budgetBytes: Long,
    deadline: FiniteDuration,
    // HEL-2256: how long opening the connection may take; `deadline` above is the read's own, on the open connection.
    connectLimit: FiniteDuration = SqlConnectDeadline.DefaultLimit,
    // HEL-2264: how long each step on the open connection, other than the query and its fetches, may take.
    stepLimit: FiniteDuration = SqlOpenConnection.DefaultLimit,
    // HEL-2279: a sync's own: the text of one payload of several rows, and what its write holds beside the rows.
    syncPayloadChars: Long = SqlSyncCharge.PayloadTextBytes,
    syncWriteBytes: Long = SqlSyncCharge.WriteBytes
) {

  /** The most the driver can hold at once: one fetch batch on PostgreSQL, one row on mysql (design D4). */
  def driverReserve(dialect: String): Long = if (dialect == "mysql") maxRowBytes else fetchBufferBytes
}

object SqlReadCaps {
  val default: SqlReadCaps = SqlReadCaps(
    SourceReadLimits.SqlFetchRows, SourceReadLimits.SqlFetchBufferBytes, SourceReadLimits.SqlMaxRowBytes, SourceReadLimits.SqlReadBudgetBytes,
    SourceReadLimits.SqlReadTimeoutSeconds.seconds)

  /** The pipeline engine's reads: the same limits, with the longer time to open the connection. */
  val engine: SqlReadCaps = default.copy(connectLimit = SqlConnectDeadline.EngineLimit)
}
