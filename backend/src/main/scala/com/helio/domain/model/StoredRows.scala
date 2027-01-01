package com.helio.domain.model

import scala.collection.immutable.TreeSet

/** HEL-606 design D5: the most a source in `incremental` mode keeps. One value, injected into the store, so a spec or the measurement can
 *  lower or raise it. The newest delivery is always kept whole; older ones stay while all three limits hold. `maxRows` must not pass the
 *  auto-run threshold (design D8, asserted by a spec). */
final case class StoredRowsCap(maxRows: Int, maxBytes: Long, maxHeapBytes: Long)

object StoredRowsCap {
  val Default: StoredRowsCap = StoredRowsCap(maxRows = 10000, maxBytes = 16L * 1024 * 1024, maxHeapBytes = 128L * 1024 * 1024)
}

/** HEL-606 design D4: how the nested objects of a source's stored rows are flattened, decided once per path, and the columns seen only as
 *  null so far. Sorted sets: the names are a sender's, and a sorted set has no hash for them to crowd. `keyColumnsWithValue` (HEL-2320) holds
 *  the row key's columns that have had a value since they were set. */
final case class StoredShape(
    structPaths: TreeSet[String] = TreeSet.empty[String],
    mapPaths: TreeSet[String] = TreeSet.empty[String],
    untyped: TreeSet[String] = TreeSet.empty[String],
    keyColumnsWithValue: TreeSet[String] = TreeSet.empty[String]
)

/** One stored delivery as a read takes it. `skippedRows` leading rows were already dropped; `heapBytes` is what a read of it claims. */
final case class StoredDelivery(rows: String, skippedRows: Int, byteCount: Int, heapBytes: Option[Long])

/** HEL-606: everything one statement reads of a webhook source, oldest delivery first. `shape` is absent when the source keeps no state
 *  (`replace` mode), and the reader then classifies for itself. `rowCap` is the store's row limit, for the run's record. */
final case class StoredWebhookRows(
    deliveries: Vector[StoredDelivery],
    shape: Option[StoredShape],
    droppedRows: Long,
    incremental: Boolean,
    rowCap: Int,
    // HEL-2279: an incremental SQL source whose last sync left new rows for the next one.
    moreRowsWaiting: Boolean = false
)
