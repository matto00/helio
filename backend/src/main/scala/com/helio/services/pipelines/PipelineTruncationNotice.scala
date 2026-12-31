package com.helio.services.pipelines

import com.helio.domain.connectors.MultiObjectMessages
import com.helio.domain.model.TruncatedRead

import java.util.Locale

/** HEL-861 (design D4/task 3.2): the ONE server-side truncation notice composer, so the API, MCP and UI surfaces all read the identical sentence
 *  rather than each composing wording that could drift. A live run result and a stored run record both use it. */
private[pipelines] object PipelineTruncationNotice {

  private val consequenceSentence: String =
    "Results computed from this run — including any filter, sort, or aggregate — describe only " +
      "that partial population, not the full source."

  /** One truncated source's clause, per design.md Decision 4's exact wording (both branches). */
  private def clause(read: TruncatedRead): String = {
    val kept = read.olderRowsDropped.map(droppedClause(read, _)).toVector ++ Option.when(read.moreRowsWaiting)(waitingClause(read))
    if (kept.isEmpty) cutClause(read) else kept.mkString(" ")
  }

  /** HEL-2279: no number, because the rows read are all the stored ones. */
  private def waitingClause(read: TruncatedRead): String =
    s"""Source "${read.dataSourceName}" has more new rows than one run reads. The next run reads on from there."""

  /** HEL-606: an incremental source read all it holds; what is missing was dropped as newer rows arrived. */
  private def droppedClause(read: TruncatedRead, dropped: Long): String = {
    def count(n: Long)  = String.format(Locale.US, "%,d", Long.box(n))
    val older           = if (dropped == 1L) "1 older row has been dropped" else s"${count(dropped)} older rows have been dropped"
    s"""Source "${read.dataSourceName}" keeps only its newest rows: this run read ${count(read.rowsRead)}, and $older."""
  }

  private def cutClause(read: TruncatedRead): String = {
    val cap = read.rowCap
    read.objectsRead match {
      // HEL-583: a multi-object read that left matching objects out. The row cap did not cut it, so it is not blamed.
      case Some(objects) =>
        val first = if (objects == 1) "matching object" else s"$objects matching objects"
        val rows  = if (read.rowsRead == 1L) "1 row" else s"${read.rowsRead} rows"
        s"""Source "${read.dataSourceName}" truncated: this run read the first $first in name order ($rows), """ +
          s"because one read covers at most ${MultiObjectMessages.BoundsText}, so other matching objects may have been left out " +
          "(the total number of rows is not known)."
      case None => rowCapClause(read, cap)
    }
  }

  private def rowCapClause(read: TruncatedRead, cap: Int): String =
    (read.availableRowCount, read.pagesFetched) match {
      case (None, Some(pages)) =>
        s"""Source "${read.dataSourceName}" truncated: this run read the first ${read.rowsRead} """ +
          s"""rows across $pages pages because of the $cap-row run cap, and more rows exist (the total is not known)."""
      case (Some(available), _) =>
        s"""Source "${read.dataSourceName}" truncated: this run read the first ${read.rowsRead} """ +
          s"""rows returned, out of $available available, because of the $cap-row run cap."""
      case (None, None) =>
        s"""Source "${read.dataSourceName}" truncated: this run read the first ${read.rowsRead} """ +
          s"""rows returned because of the $cap-row run cap, and more rows exist (the total is not known)."""
    }

  /** `None` when nothing was truncated. When more than one source was truncated, each is named with its own counts, followed once by the shared
   *  consequence sentence. */
  def compose(reads: Vector[TruncatedRead]): Option[String] =
    if (reads.isEmpty) None
    else Some((reads.map(clause) :+ consequenceSentence).mkString(" "))
}
