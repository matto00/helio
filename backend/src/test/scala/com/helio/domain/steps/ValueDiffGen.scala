package com.helio.domain.steps

import com.helio.testsupport.SameHashNames

import java.lang.{Double => JDouble}
import java.math.{BigDecimal => JBigDecimal}
import scala.collection.{Map => CMap, Seq => CSeq}
import scala.util.Random

/** HEL-2222: cell values for the differential test, in profiles that put equal numbers of different types, NaN boxes, `java.math.BigDecimal` scales and
 *  strings forced to a given `##` in one hash code.
 *
 *  By construction no profile makes a rounding pair `R` or a cross-hash pair `H` of design D3a (the oracle's exclusion): every `Long`, `Double` and `Float`
 *  that can be `==` is exactly equal to the others, and the only `Long`s beyond 2^53 are powers of two or random ones no `Double` here equals. */
object ValueDiffGen {
  val ProfileCount = 8

  /** One trial's values: a fresh draw each time, except the one NaN box of the trial (`sharedNaN`). */
  final class Draws(rng: Random, profile: Int) {
    private val sharedNaN: Any = Double.NaN

    private def oneOf[A](xs: A*): A = xs(rng.nextInt(xs.size))

    private def numberEqualTo(k: Int): Any = oneOf[Any](k, k.toLong, k.toDouble, k.toFloat, BigDecimal(k), BigDecimal(s"$k.00"), BigInt(k), k.toShort)

    private def fraction: Any = oneOf[Any](0.5, 0.5f, BigDecimal("0.5"), 0.1, BigDecimal("0.1"), 0.1f, 1.1, 1.1f, BigDecimal("1.10"), 2.25, 2.25f, -0.5)

    private def power: Any = {
      val e = 53 + rng.nextInt(10)
      // no BigDecimal of a power of two: it is `==` to the Long but not to the Double of that value (their shortest decimals differ), so a Long, a Double and
      // that BigDecimal are not transitively equal, and today's `toSet` (count_distinct) and `groupBy` disagree on them (see design D3a, executor note)
      oneOf[Any](math.pow(2, e), 1L << e, math.pow(2, e).toFloat)
    }

    private def crowded(h: Int): Any = {
      val i = rng.nextInt(16)
      if (rng.nextInt(3) == 0) SameHashNames.withHash(h, SameHashNames.colliding(i, 4)) else numberEqualTo(h)
    }

    private def javaBig: Any = oneOf[Any](new JBigDecimal("1"), new JBigDecimal("1.0"), new JBigDecimal("1.00"), 1, 1.0, BigDecimal(1), new JBigDecimal("2"))

    def value: Any = profile match {
      case 0 => if (rng.nextBoolean()) rng.nextInt(12) else s"s${rng.nextInt(12)}"
      case 1 => rng.nextInt(10) match {
          case 0 | 1 | 2 | 3 => numberEqualTo(rng.nextInt(5))
          case 4 | 5         => fraction
          case 6             => power
          case 7             => (rng.nextLong() & 0x7fffffffffffffffL) | (1L << 56)
          case 8             => -0.0
          case _             => 0.0
        }
      case 2 => if (rng.nextInt(4) == 0) s"p${rng.nextInt(6)}" else SameHashNames.colliding(rng.nextInt(24), 3)
      case 3 => crowded(1)
      case 4 =>
        oneOf[Any](
          null, true, false, List(1), Vector(1), Vector(1L), Tuple1(1), ("a", 1), Map("a" -> 1), Map("a" -> 1L), Vector("a", Vector(1)), List("a", List(1.0)), 7,
          "7", Set(1), Set(1.0)
        )
      case 5 => rng.nextInt(5) match {
          case 0 => Double.NaN
          case 1 => Float.NaN
          case 2 => sharedNaN
          case 3 => rng.nextInt(3)
          case _ => Vector(Double.NaN)
        }
      case 6 => javaBig
      // `2^60` as a Double, a Long and a BigDecimal have one `##` (268435456)
      case _ => oneOf[Any](crowded(268435456), math.pow(2, 60), 1L << 60)
    }

    def valueWithNulls: Any = if (rng.nextInt(5) == 0) null else value
  }

  /** `show` is the comparison text of two outputs: classes of numbers, sequences and maps (which instance of `==` values survived; which order a later step
   *  adding a column builds in), map entries in iteration order (the JSON field order), nothing else. */
  def show(x: Any): String = x match {
    case null                       => "null"
    // the class of a map is part of the text: a later step that adds a column builds in insertion order from a Map1..Map4 and in hash order from a HashMap
    case m: CMap[_, _] => m.iterator.map { case (k, v) => s"$k=>${show(v)}" }.mkString(s"${m.getClass.getSimpleName}{", ",", "}")
    case s: CSeq[_] => s.map(show).mkString(s"${s.getClass.getSimpleName}[", ",", "]")
    case d: JDouble if d.isNaN => "Double:NaN"
    case other                      => s"${other.getClass.getSimpleName}:$other"
  }

  def showRows(rows: Seq[Map[String, Any]]): String = rows.map(show).mkString("\n")
}
