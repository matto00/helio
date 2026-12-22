package com.helio.domain.steps

import java.lang.{Boolean => JBoolean}
import java.math.{BigDecimal => JBigDecimal, BigInteger}
import java.util.{Arrays, Comparator}
import scala.collection.{Map => CMap, Seq => CSeq, Set => CSet}

/** HEL-2222: a sort key for a cell value, used by [[ValueGroups]] to find the keys that can be `==` to a value inside ONE crowded hash code without comparing it
 *  with every key there.
 *
 *  The only contract: if `a == b` (Scala's `==`, cooperative across number types) and both have one `##`, then `compare(of(a), of(b)) == 0`. The reverse need not
 *  hold (a tie means "compare with `==`"), so a canon may be coarser than `==`, never finer. The tie-break is a [[ValueGroups]] concern.
 *
 *  Numbers are the hard part: `1`, `1L`, `1.0`, `BigDecimal(1)` are all `==`, `BigDecimal("0.1") == 0.1d` but `1.1f != 1.1d`. So an integer, a `BigInt` and a
 *  WHOLE `Double`/`Float` are compared by exact value (a `Double` of `2^60` is `==` to the `Long` `2^60`, and both have `##` 268435456); a fractional `Double` by
 *  its shortest decimal (`BigDecimal.decimal`, as Scala's own `BigDecimal.equals` does) and a fractional `Float` by that of its widened `Double`. Scala's `==`
 *  is not transitive between numbers of different types, so a handful of pairs (a rounding pair, see design D3a) are split here although `==` joins them. */
private[steps] object ValueCanon {

  /** `rank` orders the kinds (null, Boolean, String, number, NaN, java.math number, group, other); within a kind the fields order. */
  sealed abstract class Canon(val rank: Int)

  private case object CNull                                           extends Canon(0)
  private final case class CBool(v: Boolean)                          extends Canon(1)
  private final case class CStr(v: String)                            extends Canon(2)
  /** `inf` is -1 or 1 for an infinity (then `v` is zero), 0 for a finite number. */
  private final case class CNum(inf: Int, v: JBigDecimal)             extends Canon(3)
  /** A NaN is `==` only to the very same box, so it is keyed by the identity of the box: separate boxes stay separate keys. */
  private final case class CNaN(identity: Int)                        extends Canon(4)
  /** A `java.math.BigDecimal` is `equals` only to one with the same value and scale, never to another kind of number. */
  private final case class CJavaBig(unscaled: BigInteger, scale: Int) extends Canon(5)
  /** Anything made of other values: a `Seq` (kind 0), a `Set` (1, sorted), a `Map` (2, sorted entries) or a `Product` (3). */
  private final class CGroup(val kind: Int, val items: Array[Canon]) extends Canon(6)
  private final case class COther(cls: String)                        extends Canon(7)

  private def exact(v: Double): Canon = CNum(0, new JBigDecimal(v))

  /** A finite or infinite floating-point number (never NaN). */
  private def widened(d: Double): Canon =
    if (d.isInfinity) CNum(if (d > 0) 1 else -1, JBigDecimal.ZERO)
    else if (d == math.rint(d)) exact(d)
    else CNum(0, JBigDecimal.valueOf(d))
  private def integral(v: Long): Canon = CNum(0, JBigDecimal.valueOf(v))

  /** No case for a `Char` (`'a' == 97` with one `##`): no step produces a Char cell, so none may be passed. */
  def of(value: Any): Canon = value match {
    case null                    => CNull
    case b: Boolean              => CBool(b)
    case s: String               => CStr(s)
    case i: Int                  => integral(i.toLong)
    case l: Long                 => integral(l)
    case s: Short                => integral(s.toLong)
    case b: Byte                 => integral(b.toLong)
    case d: Double               => if (d.isNaN) CNaN(System.identityHashCode(value.asInstanceOf[AnyRef])) else widened(d)
    case f: Float                => if (f.isNaN) CNaN(System.identityHashCode(value.asInstanceOf[AnyRef])) else widened(f.toDouble)
    case n: BigDecimal           => CNum(0, n.bigDecimal)
    case n: BigInt               => CNum(0, new JBigDecimal(n.bigInteger))
    case n: JBigDecimal          => CJavaBig(n.unscaledValue, n.scale)
    case n: BigInteger           => CJavaBig(n, 0)
    // a Seq before a Product: a List is both, and `List(1) == Vector(1)`
    case s: CSeq[_] => new CGroup(0, canons(s.iterator, s.size))
    case s: CSet[_] => new CGroup(1, sorted(canons(s.iterator, s.size)))
    case m: CMap[_, _] =>
      val entries = new Array[Canon](m.size)
      var i       = 0
      m.iterator.foreach { case (k, v) => entries(i) = new CGroup(0, Array[Canon](of(k), of(v))); i += 1 }
      new CGroup(2, sorted(entries))
    // no class name: a tuple and a case class of the same fields may tie, and `==` then tells them apart
    case p: Product => new CGroup(3, Array.tabulate[Canon](p.productArity)(i => of(p.productElement(i))))
    case other      => COther(other.getClass.getName)
  }

  private def canons(items: Iterator[Any], size: Int): Array[Canon] = {
    val out = new Array[Canon](size)
    var i   = 0
    while (items.hasNext && i < size) { out(i) = of(items.next()); i += 1 }
    out
  }

  private def sorted(items: Array[Canon]): Array[Canon] = { Arrays.sort(items, comparator); items }

  private def compareAll(a: Array[Canon], b: Array[Canon]): Int = {
    val bySize = Integer.compare(a.length, b.length)
    if (bySize != 0) bySize
    else {
      var i      = 0
      var result = 0
      while (result == 0 && i < a.length) { result = compare(a(i), b(i)); i += 1 }
      result
    }
  }

  /** Kinds first by rank (no allocation), then the fields of two canons of one kind. */
  def compare(a: Canon, b: Canon): Int = {
    val byKind = Integer.compare(a.rank, b.rank)
    if (byKind != 0) byKind
    else
      a match {
        case x: CStr     => x.v.compareTo(b.asInstanceOf[CStr].v)
        case x: CNum     => val y = b.asInstanceOf[CNum]; if (x.inf != y.inf) Integer.compare(x.inf, y.inf) else x.v.compareTo(y.v)
        case x: CGroup   => val y = b.asInstanceOf[CGroup]; if (x.kind != y.kind) Integer.compare(x.kind, y.kind) else compareAll(x.items, y.items)
        case x: CBool    => JBoolean.compare(x.v, b.asInstanceOf[CBool].v)
        case x: CNaN     => Integer.compare(x.identity, b.asInstanceOf[CNaN].identity)
        case x: CJavaBig =>
          val y       = b.asInstanceOf[CJavaBig]
          val byValue = x.unscaled.compareTo(y.unscaled)
          if (byValue != 0) byValue else Integer.compare(x.scale, y.scale)
        case x: COther => x.cls.compareTo(b.asInstanceOf[COther].cls)
        case _         => 0
      }
  }

  val comparator: Comparator[Canon] = (a: Canon, b: Canon) => compare(a, b)
}
