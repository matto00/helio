package com.helio.domain.engine

import spray.json._

import java.math.BigInteger
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.Arrays
import scala.collection.immutable.TreeSet

/** HEL-609 D2: the key of one row, the first [[Bytes]] bytes of SHA-256 over the source id and the values of its key columns, as the row is
 *  flattened under the source's map paths. Values compare as in the pipeline `dedupe` step, except that two different numbers are never
 *  equal. A row with no value in any key column has no key: all zero bytes. Only the hash is ever stored; nothing here is logged. */
object RowKeyHash {
  val Bytes: Int = 16

  private val NoValue: Byte = 0
  private val Flag: Byte    = 1
  private val Number: Byte  = 2
  private val Text: Byte    = 3

  /** [[Bytes]] per row of `keys`, and (HEL-2320) the key columns that held a value in a row. */
  final case class Hashed(keys: Array[Byte], columnsWithValue: TreeSet[String])

  def of(sourceId: String, columns: Vector[String], row: JsObject, mapPaths: Set[String]): Array[Byte] =
    hash(sourceId, valuesOf(columns, row, mapPaths))

  /** The value of each key column in a row; `None` for a column it has no value in. */
  private def valuesOf(columns: Vector[String], row: JsObject, mapPaths: Set[String]): Vector[Option[JsValue]] = {
    val leaves = JsonFlattener.leaves(row, mapPaths).toMap
    columns.map(c => leaves.get(c).filter(_ != JsNull))
  }

  private def hash(sourceId: String, values: Vector[Option[JsValue]]): Array[Byte] =
    if (values.forall(_.isEmpty)) new Array[Byte](Bytes)
    else {
      val digest = MessageDigest.getInstance("SHA-256")
      text(digest, sourceId)
      values.foreach {
        case None               => digest.update(NoValue)
        case Some(JsBoolean(b)) => digest.update(Flag); digest.update(if (b) 1.toByte else 0.toByte)
        case Some(JsNumber(n))  => digest.update(Number); number(digest, n)
        case Some(JsString(s))  => digest.update(Text); text(digest, s)
        // An array or a map column: its compact text, which is what the step compares.
        case Some(other) => digest.update(Text); text(digest, other.compactPrint)
      }
      Arrays.copyOf(digest.digest(), Bytes)
    }

  /** The keys in row order. `rows` are objects: the stored form of a delivery. The first `skipped` rows were dropped by the cap, so their
   *  values do not count. */
  def ofRows(sourceId: String, columns: Vector[String], rows: Seq[JsValue], mapPaths: Set[String], skipped: Int = 0): Hashed = {
    val out  = new Array[Byte](rows.size * Bytes)
    var seen = TreeSet.empty[String]
    rows.iterator.zipWithIndex.foreach { case (row, i) =>
      row match {
        case o: JsObject =>
          val values = valuesOf(columns, o, mapPaths)
          System.arraycopy(hash(sourceId, values), 0, out, i * Bytes, Bytes)
          if (i >= skipped && seen.size < columns.size)
            columns.iterator.zip(values.iterator).foreach { case (column, value) => if (value.isDefined) seen += column }
        case _ => ()
      }
    }
    Hashed(out, seen)
  }

  private def int(digest: MessageDigest, n: Long): Unit =
    (56 to 0 by -8).foreach(shift => digest.update((n >>> shift).toByte))

  private def bytes(digest: MessageDigest, value: Array[Byte]): Unit = {
    int(digest, value.length.toLong)
    digest.update(value)
  }

  private def text(digest: MessageDigest, value: String): Unit = bytes(digest, value.getBytes(UTF_8))

  /** The unscaled value and scale with trailing zeros gone, so 1, 1.0 and 1e0 are one. The scale is kept as a `Long`: `stripTrailingZeros`
   *  throws where an extreme exponent leaves the `Int` range. */
  private def number(digest: MessageDigest, n: BigDecimal): Unit = {
    var unscaled: BigInteger = n.underlying.unscaledValue
    var scale: Long          = n.underlying.scale.toLong
    if (unscaled.signum == 0) scale = 0L
    else {
      var split = unscaled.divideAndRemainder(BigInteger.TEN)
      while (split(1).signum == 0) {
        unscaled = split(0)
        scale -= 1
        split = unscaled.divideAndRemainder(BigInteger.TEN)
      }
    }
    bytes(digest, unscaled.toByteArray)
    int(digest, scale)
  }
}
