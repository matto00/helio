package com.helio.testsupport

import com.helio.domain.engine.SourceReadLimits
import spray.json._

/** Batches whose nested-name cost is exactly the limit (HEL-2205), with the cost counted here by plain string building, independently of the code under test. */
object BoundaryBatches {

  /** The counted length of `s` as written in JSON, at most (control 6, quote and backslash 2, anything else 1). */
  def counted(s: String): Long = s.map(c => if (c < ' ') 6L else if (c == '"' || c == '\\') 2L else 1L).sum

  /** Every nested name of a batch as `leaves` would build it, with every row's own copy: (all of them, the distinct ones). A top-level key builds no name. */
  def names(rows: Seq[JsObject]): (Vector[String], Set[String]) = {
    def under(prefix: String, o: JsObject, depth: Int): Vector[String] =
      o.fields.toVector.flatMap { case (k, v) =>
        val name = if (prefix.isEmpty) k else s"$prefix.$k"
        val own  = if (prefix.isEmpty) Vector.empty else Vector(name)
        v match {
          case n: JsObject if depth < 9 => own ++ under(name, n, depth + 1)
          case _                        => own
        }
      }
    val all = rows.toVector.flatMap(under("", _, 0))
    (all, all.toSet)
  }

  def repeatedCost(rows: Seq[JsObject]): Long = names(rows)._1.map(n => math.max(0L, counted(n) - SourceReadLimits.NestedNameFreeChars)).sum
  def distinctCost(rows: Seq[JsObject]): Long = names(rows)._2.toSeq.map(counted).sum

  val FieldsAtLimit: Int = 65536

  private def fieldName(i: Int, width: Int, extra: Int): String = ("f%0" + (width - 1) + "d").format(i) + "x" * extra

  /** One row: `key` over 65,536 numeric fields named `width` characters, each name costing exactly 64 past the allowance (so the repeated cost is exactly
   *  4,194,304); the last field name is `extra` characters longer, which makes the cost that many characters more. */
  def atRepeatedLimit(key: String, width: Int, extra: Int = 0): JsObject =
    JsObject(key -> JsObject((0 until FieldsAtLimit).map(i => fieldName(i, width, if (i == FieldsAtLimit - 1) extra else 0) -> (JsNumber(i): JsValue)).toMap))

  /** 262,144 four-character fields under a 59-character parent: every name counts 64, none repeated past the allowance, and together exactly 16,777,216. */
  def atDistinctLimit(extra: Int = 0): JsObject = {
    val n = 262144
    JsObject(("p" * 59) -> JsObject((0 until n).map { i =>
      val base = ("0000" + Integer.toString(i, 36)).takeRight(4)
      (if (i == 0) base + "x" * extra else base) -> (JsNumber(i): JsValue)
    }.toMap))
  }

  /** Fields at the last depth level (depth 9): `t` > `q` x 8 > fields, padded so the distinct names count exactly 16,777,216 (+ `extra`). */
  def atDistinctLimitDeep(extra: Int = 0): JsObject = {
    val parent = "p" * 43
    def chain(inner: JsObject): JsObject = (1 to 8).foldLeft(inner)((acc, _) => JsObject("q" -> acc))
    def build(n: Int, pad: Int): JsObject =
      JsObject(parent -> chain(JsObject((0 until n).map { i =>
        val base = ("0000" + Integer.toString(i, 36)).takeRight(4)
        (if (i == 0) base + "x" * pad else base) -> (JsNumber(i): JsValue)
      }.toMap)))
    // The chain's own names are the distinct cost that is not a field; find the field count and the padding that make the total exact.
    val chainCost = distinctCost(Seq(build(0, 0)))
    val room      = SourceReadLimits.MaxDistinctNestedNameChars - chainCost
    val fields    = (room / 64).toInt
    build(fields, (room % 64).toInt + extra)
  }

  /** `rows` copies of one row whose only names past the allowance are its ten fields at the last depth level (depth 9): a 43-character top key, eight one-character
   *  objects (59 characters of prefix), fields of 14 characters (counted 74, so 10 past the allowance each). The names are the same in every row, so the distinct
   *  total stays tiny and only the repeated-text count (100 per row) can refuse it. */
  def deepSharedRows(rows: Int): Vector[JsObject] = {
    val fields = JsObject((0 until 10).map(i => f"deepfield$i%05d".take(14) -> (JsNumber(i): JsValue)).toMap)
    val row    = JsObject(("p" * 43) -> (1 to 8).foldLeft(fields)((acc, _) => JsObject("q" -> acc)))
    Vector.fill(rows)(row)
  }

  /** One row: a 1,000-character key over 4,500 empty objects. Only the repeated-text limit refuses it (about 4.2 million past the allowance; the distinct names
   *  total about 4.5 million, far under their limit), and no name in it belongs to a leaf. */
  def emptyObjectChildren: JsObject =
    JsObject(("e" * 1000) -> JsObject((0 until 4500).map(i => f"c$i%04d" -> (JsObject(): JsValue)).toMap))

  /** One row whose `a.b` is hidden from the walk pass (a literal key classified as a map) while the classification pass still visits what is under the nested
   *  `a` > `b`: 2,200 distinct 2,000-character keys, each holding an empty object. Five rows give the literal `a.b` the shape of a map. */
  def classificationOnly: Vector[JsObject] = {
    val big = JsObject("b" -> JsObject((0 until 2200).map(i => (f"k$i%05d" + "z" * 1995) -> (JsObject(): JsValue)).toMap))
    (0 until 5).map { i =>
      val literal = "a.b" -> (JsObject(s"u$i" -> JsNumber(i)): JsValue)
      JsObject((if (i == 0) Vector(literal, "a" -> (big: JsValue)) else Vector(literal)).toMap)
    }.toVector
  }
}
