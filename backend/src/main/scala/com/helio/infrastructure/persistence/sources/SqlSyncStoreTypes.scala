package com.helio.infrastructure.persistence.sources

import com.helio.domain.connectors.SqlCursorValue
import com.helio.domain.model.SqlSourceConfig

import java.time.Instant

/** HEL-2279: what an incremental SQL source holds beside its rows. A sync reads it before it reads the database (design D3.1) and
 *  writes only if `syncVersion`, the query and the column are still these. An absent state row is version 0. */
final case class SqlSyncState(
    config: SqlSourceConfig,
    syncVersion: Long = 0L,
    // The last value read and, of the live rows, how many newest ones have it (D6).
    cursor: Option[SqlCursorValue] = None,
    cursorRows: Int = 0,
    cursorDigest: Option[Array[Byte]] = None,
    lastSyncedAt: Option[Instant] = None,
    moreRowsWaiting: Boolean = false,
    olderRowsUnread: Boolean = false,
    storedRows: Long = 0L,
    droppedRows: Long = 0L,
    lastDroppedAt: Option[Instant] = None
)

/** The new last value: `rows` of the rows read have it, and `digest` is [[SqlRowDigest]] of exactly those. */
final case class SqlSyncCursor(value: SqlCursorValue, rows: Int, digest: Array[Byte])

/** One sync's rows, in cursor order, and what follows from the read. `read` is the state the read started from.
 *  `cursor` is absent when no row was read. `readAtLast` says that rows at `read.cursor` were among those read.
 *  `olderRowsUnread` is set by a first sync only. */
final case class SqlSyncWrite(
    read: SqlSyncState,
    payloads: Vector[AppendBatch],
    cursor: Option[SqlSyncCursor],
    readAtLast: Boolean,
    moreRowsWaiting: Boolean,
    olderRowsUnread: Option[Boolean],
    syncedAt: Instant
)

sealed trait SqlSyncWriteResult
object SqlSyncWriteResult {
  case object Written extends SqlSyncWriteResult
  /** Another sync, or a clearing, wrote since `read` (D3: the sync starts again). Nothing is written. */
  case object Overtaken extends SqlSyncWriteResult
  /** The source is gone, not incremental any more, or has another query or column. Nothing is written. */
  case object Changed extends SqlSyncWriteResult
  final case class Refused(message: String) extends SqlSyncWriteResult
}

/** A settings edit of a SQL source that can remove stored rows (D8). */
final case class SqlSettingsChange(config: SqlSourceConfig, rename: Option[String], clearStoredRows: Boolean, updatedAt: Instant)

sealed trait SqlSettingsResult
object SqlSettingsResult {
  case object Written extends SqlSettingsResult
  case object NotFound extends SqlSettingsResult
  /** The stored config is not the one the edit was decided on. */
  case object Moved extends SqlSettingsResult
  case object TlsWeakenedByToken extends SqlSettingsResult
  /** The change removes rows and `clearStoredRows` was not set; `rows` are stored. */
  final case class RowsWouldBeRemoved(rows: Long) extends SqlSettingsResult
}
