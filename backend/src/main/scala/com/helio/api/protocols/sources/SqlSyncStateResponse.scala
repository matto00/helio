package com.helio.api.protocols.sources

/** HEL-2279 D8: what an owner is shown about a SQL source's sync. `lastValue` is the cursor's stored text; `syncMode` is `replace` for a
 *  source that reads all rows, whose other numbers are then zero. */
final case class SqlSyncStateResponse(
    syncMode: String,
    cursorColumn: Option[String],
    storedRows: Long,
    droppedRows: Long,
    lastDroppedAt: Option[String],
    lastValue: Option[String],
    lastSyncedAt: Option[String],
    moreRowsWaiting: Boolean,
    olderRowsUnread: Boolean
)
