package com.helio.services.sources

import spray.json._

import java.io.{BufferedOutputStream, DataOutputStream, OutputStream}
import java.security.{DigestOutputStream, MessageDigest}

/** HEL-604: a SHA-256 of JSON values, so two parsed trees can be compared without holding both at once. Each value is written with its
 *  kind and its length, object keys in order; a number is its exact scale and digits. */
private[sources] object JsonValueDigest {

  /** Digits a `long` holds. */
  private val LongDigits = 18

  def of(values: Vector[JsValue]): Array[Byte] = {
    val sha = MessageDigest.getInstance("SHA-256")
    val out = new DataOutputStream(new BufferedOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), sha), 8192))

    def text(s: String): Unit = { out.writeInt(s.length); out.writeChars(s) }

    def number(n: java.math.BigDecimal): Unit = {
      out.writeInt(n.scale)
      // A short number's digits as a long: `unscaledValue` would cache a BigInteger on every number of the tree being digested.
      if (n.precision <= LongDigits) { out.writeByte(0); out.writeLong(n.scaleByPowerOfTen(n.scale).longValue) }
      else {
        val digits = n.unscaledValue.toByteArray
        out.writeByte(1); out.writeInt(digits.length); out.write(digits)
      }
    }

    // Recursion is bounded by the parser's depth limit.
    def walk(value: JsValue): Unit = value match {
      case JsNull       => out.writeByte('n')
      case JsBoolean(b) => out.writeByte(if (b) 't' else 'f')
      case JsNumber(n)  => out.writeByte('d'); number(n.bigDecimal)
      case JsString(s)  => out.writeByte('s'); text(s)
      case JsArray(es)  => out.writeByte('a'); out.writeInt(es.size); es.foreach(walk)
      case JsObject(fields) =>
        out.writeByte('o')
        out.writeInt(fields.size)
        fields.keys.toVector.sorted.foreach { key => text(key); walk(fields(key)) }
    }

    out.writeInt(values.size)
    values.foreach(walk)
    out.flush()
    sha.digest()
  }
}
