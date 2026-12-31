package com.helio.domain.connectors

/** HEL-2279 D4: which of the rows a sync asked for it keeps. `values` are those rows' cursor values, oldest first; a read asks for
 *  `n + 2` of them. `None`: `n + 1` rows have one value, so no later sync could pass it. */
object SqlSyncSelection {

  /** Rows `from` until `until` are stored. */
  final case class Kept(from: Int, until: Int, moreWaiting: Boolean, olderUnread: Boolean)

  /** A first sync keeps the newest `n`. What it leaves is older and no sync reads it, so nothing is waiting. */
  def first(values: Vector[SqlCursorValue], n: Int): Option[Kept] = {
    val size = values.size
    if (size > n && values(size - 1) == values(size - 1 - n)) None
    else Some(Kept(math.max(0, size - n), size, moreWaiting = false, olderUnread = size > n))
  }

  /** A later sync reads upward and keeps the oldest `n`. When those share one value and the next row has a newer one, that row is
   *  kept too: every row of the shared value has then been read, and the last value moves. */
  def later(values: Vector[SqlCursorValue], n: Int): Option[Kept] = {
    val size = values.size
    if (size <= n) Some(Kept(0, size, moreWaiting = false, olderUnread = false))
    else if (values(0) == values(n)) None
    else {
      val kept = if (values(0) == values(n - 1)) n + 1 else n
      Some(Kept(0, kept, moreWaiting = size > kept, olderUnread = false))
    }
  }
}
