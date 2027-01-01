package com.helio.domain.connectors

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets.ISO_8859_1

/** HEL-2346: walks the content of a message the driver reads by content rather than by its stated size, byte by byte, so that the caller
 *  can require the two to end together. Each rule names the next field; [[done]] marks the end of the content. */
private[connectors] final class PgContent {

  private var fixedLeft                     = 0 // bytes left of a fixed field; 0 while in a C string
  private var value                         = 0
  private var fixedThen: Int => Unit        = _
  private var stringThen: () => Unit        = _
  private var collected: ByteArrayOutputStream = _
  private var finished                      = false
  private var free                          = false

  /** Every field has been walked. */
  def complete: Boolean = finished

  /** The rest of the message is read by its stated size, so any bytes may follow. */
  def openEnded: Boolean = free

  /** False when a byte arrives after the last field. */
  def accept(b: Int): Boolean =
    if (finished) free
    else {
      if (fixedLeft > 0) {
        value = value << 8 | b
        fixedLeft -= 1
        if (fixedLeft == 0) fixedThen(value)
      } else if (b == 0) stringThen()
      else if (collected != null) collected.write(b)
      true
    }

  private def done(): Unit = finished = true

  private def anything(): Unit = { free = true; finished = true }

  private def fixed(bytes: Int)(then_ : Int => Unit): Unit = {
    fixedLeft = bytes
    value = 0
    fixedThen = then_
  }

  private def string(then_ : () => Unit): Unit = {
    fixedLeft = 0
    stringThen = then_
  }

  private def strings(count: Int): Unit = if (count <= 0) done() else string(() => strings(count - 1))

  /** A setting: its name, then its value. */
  def setting(name: String => Unit): Unit = {
    collected = new ByteArrayOutputStream()
    string { () =>
      val bytes = collected
      collected = null
      name(new String(bytes.toByteArray, ISO_8859_1))
      strings(1)
    }
  }

  def parameterDescription(): Unit = fixed(2)(count => if (count == 0) done() else fixed(4 * count)(_ => done()))

  /** Calls `column(type oid, format)` for each column. */
  def rowDescription(column: (Int, Int) => Unit): Unit = {
    def next(left: Int): Unit =
      if (left == 0) done()
      else
        string { () =>
          fixed(6) { _ => // table oid, attribute number
            fixed(4) { oid =>
              fixed(6) { _ => // type length, type modifier
                fixed(2) { format => column(oid, format); next(left - 1) }
              }
            }
          }
        }
    fixed(2)(next)
  }

  def authentication(): Unit = {
    def mechanisms(): Unit = string(() => fixed(1)(b => if (b == 0) done() else mechanisms()))
    fixed(4) {
      case 0 | 3 | 7 | 9 => done()
      case 5             => fixed(4)(_ => done())
      case 10            => mechanisms()
      case _             => anything() // read by the stated size, or refused by the driver
    }
  }

  def negotiation(): Unit = fixed(4)(_ => fixed(4)(strings))
}

/** HEL-2346: what is known of a column's cells from its type. */
private[connectors] object PgColumnTypes {

  /** The driver's built-in types that may arrive in binary and are not arrays. */
  private val Binary = Set(17, 20, 21, 23, 600, 603, 700, 701, 1082, 1083, 1114, 1184, 1266, 1700, 2950)

  /** The driver's array types that it would ask for in binary: `binaryTransferDisable` names them. */
  val BinaryArrays = "1001,1005,1007,1009,1015,1016,1021,1022,1028"

  /** Types the driver knows without looking them up. */
  private val BuiltIn = Binary ++ Set(16, 18, 19, 25, 26, 114, 142, 790, 1042, 1043, 1186, 1560, 1562)

  def isBuiltIn(oid: Int): Boolean = BuiltIn.contains(oid)

  def mayBeBinary(oid: Int): Boolean = Binary.contains(oid)

  /** The longest cell PostgreSQL writes for a type that Helio can read; no bound for other types. */
  def longestCell(oid: Int): Int = oid match {
    case 16 | 20 | 21 | 23 | 26 | 1560                          => 20     // boolean, whole numbers, bit
    case 700 | 701 | 790 | 1082 | 1083 | 1114 | 1184 | 1266     => 64     // floating point, money, dates and times
    case 1700                                                   => 147457 // numeric
    case _                                                      => Int.MaxValue
  }
}
