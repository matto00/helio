package com.helio.domain.model

import spray.json._

/** HEL-604, HEL-2270: the one rule for whether a value can be stored and read back. A webhook delivery and a dataset write are
 *  both checked by it. */
object StorableJson {

  /** Why a value is refused. No message built from it may quote the value. */
  sealed trait Problem
  case object Character extends Problem
  case object Number extends Problem

  /** No U+0000 (jsonb refuses it, in a column name and in a run's snapshot of a value), no U+FFFF (spray's parser reads it as end of
   *  input, so the stored text could not be parsed again) and no unpaired surrogate (encoding turns it into `?`, which can merge two
   *  names). */
  def storableText(s: String): Boolean = {
    var i  = 0
    var ok = true
    while (ok && i < s.length) {
      val c = s.charAt(i)
      if (c == 0.toChar || c == 0xffff.toChar || java.lang.Character.isLowSurrogate(c)) ok = false
      else if (java.lang.Character.isHighSurrogate(c)) {
        ok = i + 1 < s.length && java.lang.Character.isLowSurrogate(s.charAt(i + 1))
        i += 1
      }
      i += 1
    }
    ok
  }

  /** The first problem at any depth: [[storableText]] of every name and string, and `numberFits` of every number. A webhook delivery
   *  passes a test that is always true (its column is `text` and its parse-back covers numbers); a dataset cell passes [[numberFits]].
   *  Recursive: every caller's value came through a parser with a depth limit. */
  def problem(value: JsValue, numberFits: BigDecimal => Boolean): Option[Problem] = value match {
    case JsString(s)  => if (storableText(s)) None else Some(Character)
    case JsNumber(n)  => if (numberFits(n)) None else Some(Number)
    case JsObject(fs) =>
      fs.iterator.map { case (k, v) => if (storableText(k)) problem(v, numberFits) else Some(Character) }.collectFirst { case Some(p) => p }
    case JsArray(es)  => es.iterator.map(problem(_, numberFits)).collectFirst { case Some(p) => p }
    case _            => None
  }

  /** Whether a number stored in a `jsonb` column can be read back and used: written out in full (as `jsonb` writes it) it is at most
   *  [[StoredJson.MaxNumberChars]], and its nearest `Double` is finite (a run and the browser read numbers as doubles, and would turn a
   *  larger one into null). The length is checked first, and computed from precision, scale and sign: writing `1e2000000000` out
   *  would allocate gigabytes. */
  def numberFits(n: BigDecimal): Boolean =
    writtenLength(n) <= StoredJson.MaxNumberChars && n.underlying.scale >= -MaxZeroExponent && !n.underlying.doubleValue.isInfinite

  /** Only a zero can be short and have a large exponent (`jsonb` writes `0e500` as `0`), and Postgres refuses `0e2000000000` outright.
   *  This is its documented most digits before the decimal point. */
  private val MaxZeroExponent: Int = 131072

  /** The characters `jsonb` writes for `n`: never an exponent, the scale's decimals kept, and no decimals for a negative scale. */
  private[helio] def writtenLength(n: BigDecimal): Long = {
    val decimal = n.underlying
    val scale   = decimal.scale.toLong
    val sign    = if (decimal.signum < 0) 1L else 0L
    if (decimal.signum == 0) { if (scale <= 0) 1L else 2L + scale }
    else {
      val digits = decimal.precision.toLong
      sign + (if (scale <= 0) digits - scale else if (digits > scale) digits + 1 else 2 + scale)
    }
  }
}
