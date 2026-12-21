package com.helio.testsupport

import spray.json._

import scala.collection.immutable.VectorMap

/** HEL-2212: field and column names picked to make a hashed map slow, and the small objects the specs build from them. */
object SameHashNames {

  /** The `i`th of 2^pairs names with ONE hash code: each bit of `i` picks `Aa` or `BB` (two strings that hash alike), so the name is `2 * pairs` characters. */
  def colliding(i: Int, pairs: Int = 16): String = (0 until pairs).map(b => if (((i >> b) & 1) == 0) "Aa" else "BB").mkString

  /** `n` different names with one hash code (n <= 2^pairs). */
  def sameHash(n: Int, pairs: Int = 16): Vector[String] = Vector.tabulate(n)(colliding(_, pairs))

  /** A name of `prefix` and seven characters chosen so that the whole name has hash code `h`. */
  private def withHash(h: Int, prefix: String): String = {
    val p31 = (0 until 7).foldLeft(1)((a, _) => a * 31)
    val off = (0 until 7).foldLeft(0L)((a, _) => a * 31 + 33)
    var v   = ((h.toLong - (prefix.hashCode * p31).toLong) - off) & 0xffffffffL
    val d   = new Array[Char](7)
    (6 to 0 by -1).foreach { i => d(i) = (33 + (v % 31)).toChar; v /= 31 }
    if (v != 0) d(0) = (d(0) + v * 31).toChar
    val s = prefix + new String(d)
    require(s.hashCode == h, s"could not build a name with hash $h")
    s
  }

  /** `n` different names (at most 2 per hash code, so the same-hash check passes them) whose hash codes all fall in ONE bucket of a Scala hashed set or map
   *  (their improved hash has its low 16 bits clear): each one is slow to put in such a collection although none is refused by the check. */
  def sameBucket(n: Int): Vector[String] =
    Vector.tabulate(n) { i => val hi = (i / 2) * 2; withHash((hi << 16) | hi, if (i % 2 == 0) "Aa" else "BB") }

  /** `n` ordinary names. */
  def plain(n: Int): Vector[String] = Vector.tabulate(n)(i => f"plain_column_name_number_$i%012d")

  def obj(names: Iterable[String]): JsObject = JsObject(VectorMap(names.toSeq.map(n => n -> (JsNumber(1): JsValue)): _*))

  // ---- names that clash only as full dotted names ----

  /** The names of 2^`blocks` strings with ONE hash code, built of the blocks `AM` and `B.` (also two strings that hash alike), each ending in `AM`:
   *  they hold between 0 and `blocks` dots, so as column names they are nested objects whose parts do not clash. */
  def dotted(blocks: Int): Vector[String] =
    Vector.tabulate(1 << blocks)(i => (0 until blocks).map(b => if (((i >> b) & 1) == 0) "AM" else "B.").mkString + "AM")

  /** The object that has a leaf at the dotted name `name`. */
  def nested(name: String): JsObject = name.split('.').toList.reverse match {
    case leaf :: parents => parents.foldLeft(JsObject(leaf -> JsNumber(1)))((inner, key) => JsObject(key -> inner))
    case Nil             => JsObject()
  }
}
