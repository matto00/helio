package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits

/** HEL-2218: how many rows one BigQuery request (`maxResults`) asks for, so an ordinary result stays under the page limit.
 *
 *  The size follows the bytes rows take on the wire. After a reply with rows, `perRow` (the largest, over every reply so far, of the reply's body
 *  size divided by its rows, rounded up) is known, and the next page asks for the rows that fit half the page limit at that width. The body counts
 *  whitespace, the schema and every other field, so it over-states the rows' own size; the maximum never shrinks, so a narrow page cannot let the
 *  size climb back. Until a reply with rows has arrived, a request asks for at most [[SeedCap]] rows (the default row cap plus the one row a read
 *  adds), and a table-mode read, which knows its top-level column count from `tables.get`, asks for fewer when that many rows of [[SeedCellBytes]]
 *  per column would not fit half the page limit. Every request asks for at least one row, never more than the rows still wanted or [[MaxPageRows]].
 *
 *  A page still over the page limit is refused by the reader as before: nothing here retries or splits it. */
private[connectors] object BigQueryPageSize {

  /** The most rows BigQuery returns for one request, whatever is asked. */
  val MaxPageRows: Int = 10000

  /** The most rows any request asks for before a reply with rows has arrived. */
  val SeedCap: Int = SourceReadLimits.DefaultRowCap + 1

  /** What one cell of a table-mode column is assumed to take on the wire, before any row has been seen. */
  val SeedCellBytes: Long = 64L

  /** The bytes a page is sized to: half the page limit, so a page that is wider than measured still fits. */
  def targetBytes(pageLimit: Long): Long = pageLimit / 2

  /** The larger of the running bytes-per-row and one reply's: `bodyBytes` over `rows`, rounded up. A reply with no rows, or whose size is unknown
   *  (`bodyBytes` below zero), leaves `perRow` as it was. */
  def widest(perRow: Long, bodyBytes: Long, rows: Int): Long =
    if (rows <= 0 || bodyBytes < 0) perRow else math.max(perRow, (bodyBytes + rows - 1) / rows)

  /** The `maxResults` of the next request. `perRow` is 0 until a reply with rows has arrived; `remaining` is the rows still wanted; `tableCols` is
   *  the top-level column count of a table-mode read, `None` for a query. */
  def rows(pageLimit: Long, perRow: Long, remaining: Int, tableCols: Option[Int]): Int = {
    val target = targetBytes(pageLimit)
    val wanted = math.max(1, remaining)
    if (perRow > 0) clamp(target / perRow, math.min(wanted, MaxPageRows))
    else clamp(tableCols.fold(SeedCap.toLong)(c => math.min(SeedCap.toLong, target / (math.max(1, c) * SeedCellBytes))), wanted)
  }

  private def clamp(n: Long, high: Int): Int = math.max(1L, math.min(n, high.toLong)).toInt
}
