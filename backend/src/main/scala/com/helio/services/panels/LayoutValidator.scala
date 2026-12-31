package com.helio.services.panels

import com.helio.domain.model.DashboardLayoutItem

import scala.collection.mutable.ArrayBuffer

/** Pure geometry validator for one breakpoint's layout (HEL-1071). Mirrors the
 *  frontend `breakpointLayout.ts` contract exactly (`rectsOverlap`, `findOverlaps`,
 *  `isItemInBounds`, `isLayoutValid`): an item is in bounds when `x >= 0`, `y >= 0`,
 *  `w >= 1`, `h >= 1`, `x + w <= cols`; two items overlap when they share any grid
 *  cell (strict inequalities, touching edges are fine). Both sides are asserted
 *  against the one shared fixture `shared-test-fixtures/layout-validity.json`.
 *
 *  Ids are plain strings so callers that have no panel ids yet (a proposal's panels)
 *  can validate under a label of their choosing. */
object LayoutValidator {

  /** The most problems one check reports; it stops looking once it has this many. */
  val MaxProblems: Int = 1000

  /** The most characters of an id or label a message quotes. */
  private val MaxQuotedChars = 100

  final case class Rect(id: String, x: Int, y: Int, w: Int, h: Int)

  sealed trait Violation { def panelIds: Vector[String] }
  /** `[earlier, later]` in input order, like the frontend's `findOverlaps`. */
  final case class Overlap(a: String, b: String) extends Violation { def panelIds: Vector[String] = Vector(a, b) }
  final case class OutOfBounds(panelId: String, reason: String) extends Violation { def panelIds: Vector[String] = Vector(panelId) }

  def toRect(item: DashboardLayoutItem): Rect = Rect(item.panelId.value, item.x, item.y, item.w, item.h)

  /** Same predicate as the frontend `rectsOverlap`; the sums are `Long` so that no coordinate wraps. */
  def rectsOverlap(a: Rect, b: Rect): Boolean =
    a.x < b.x.toLong + b.w && a.x.toLong + a.w > b.x && a.y < b.y.toLong + b.h && a.y.toLong + a.h > b.y

  /** Same predicate as the frontend `isItemInBounds`. */
  def isInBounds(item: Rect, cols: Int): Boolean =
    item.x >= 0 && item.y >= 0 && item.w >= 1 && item.h >= 1 && item.x.toLong + item.w <= cols

  private def boundsReason(item: Rect, cols: Int): String =
    s"x=${item.x}, y=${item.y}, w=${item.w}, h=${item.h} in a $cols-column grid"

  /** Out-of-bounds items first (input order), then the overlapping pairs (input order): all of them while there are at most
   *  [[MaxProblems]] problems, else [[MaxProblems]] of them. */
  def violations(items: Vector[Rect], cols: Int): Vector[Violation] = firstViolations(items, cols, MaxProblems)

  def isValid(items: Vector[Rect], cols: Int): Boolean = firstViolations(items, cols, 1).isEmpty

  private def firstViolations(items: Vector[Rect], cols: Int, limit: Int): Vector[Violation] = {
    val outside = items.iterator.filterNot(isInBounds(_, cols)).take(limit)
      .map(i => OutOfBounds(i.id, boundsReason(i, cols))).toVector
    outside ++ overlappingPairs(items, limit - outside.size).map { case (i, j) => Overlap(items(i).id, items(j).id) }
  }

  /** At most `limit` overlapping index pairs, sorted. One pass down the grid: an item is compared only with the items still
   *  open at its top edge. In-bounds items open at one height that do not overlap number at most `cols`, so every further
   *  one adds to the pairs counted against `limit`, which keeps the open list short. */
  private def overlappingPairs(items: Vector[Rect], limit: Int): Vector[(Int, Int)] = {
    val found = ArrayBuffer.empty[(Int, Int)]
    if (limit > 0) {
      val open  = ArrayBuffer.empty[Int]
      val order = items.indices.sortBy(i => (items(i).y, i)).iterator
      while (found.size < limit && order.hasNext) {
        val next = order.next()
        val item = items(next)
        open.filterInPlace(i => items(i).y.toLong + items(i).h > item.y)
        val others = open.iterator
        while (found.size < limit && others.hasNext) {
          val other = others.next()
          if (rectsOverlap(items(other), item)) found += ((math.min(other, next), math.max(other, next)))
        }
        open += next
      }
    }
    found.sorted.toVector
  }

  /** `id` as a message quotes it: a long one is cut short. */
  def shortened(id: String): String = if (id.length <= MaxQuotedChars) id else id.take(MaxQuotedChars) + "..."

  def describe(v: Violation): String = v match {
    case Overlap(a, b)        => s"panels '${shortened(a)}' and '${shortened(b)}' overlap"
    case OutOfBounds(id, why) => s"panel '${shortened(id)}' is out of bounds ($why)"
  }
}
