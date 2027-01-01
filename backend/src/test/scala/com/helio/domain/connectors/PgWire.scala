package com.helio.domain.connectors

import java.io.{ByteArrayOutputStream, DataOutputStream}
import java.nio.charset.StandardCharsets.UTF_8

/** HEL-2346: the PostgreSQL v3 messages a scripted server (and the stream spec) sends. */
object PgWire {

  val TextOid = 25
  val Int4Oid = 23

  private def bytes(write: DataOutputStream => Unit): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    write(new DataOutputStream(out))
    out.toByteArray
  }

  def concat(parts: Array[Byte]*): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    parts.foreach(p => out.write(p))
    out.toByteArray
  }

  def int2(v: Int): Array[Byte] = bytes(_.writeShort(v))
  def int4(v: Int): Array[Byte] = bytes(_.writeInt(v))
  def cstr(s: String): Array[Byte] = concat(s.getBytes(UTF_8), Array[Byte](0))

  /** A message whose stated size covers exactly `body`. */
  def msg(kind: Char, body: Array[Byte]): Array[Byte] = stated(kind, body.length + 4, body)

  /** A message with the size stated as given. */
  def stated(kind: Char, size: Int, body: Array[Byte]): Array[Byte] = concat(Array(kind.toByte), int4(size), body)

  def column(name: String, oid: Int = TextOid, format: Int = 0): Array[Byte] =
    concat(cstr(name), int4(0), int2(0), int4(oid), int2(-1), int4(-1), int2(format))

  def rowDescription(columns: Array[Byte]*): Array[Byte] = msg('T', concat(int2(columns.size) +: columns: _*))

  def cell(value: Array[Byte]): Array[Byte] = concat(int4(value.length), value)
  val NullCell: Array[Byte] = int4(-1)
  def text(value: String): Array[Byte] = cell(value.getBytes(UTF_8))

  def row(cells: Array[Byte]*): Array[Byte] = msg('D', concat(int2(cells.size) +: cells: _*))

  def command(tag: String): Array[Byte] = msg('C', cstr(tag))
  def ready(status: Char = 'I'): Array[Byte] = msg('Z', Array(status.toByte))
  def setting(name: String, value: String): Array[Byte] = msg('S', concat(cstr(name), cstr(value)))

  private def fields(severity: String, code: String, message: String): Array[Byte] =
    concat(cstr(s"S$severity"), cstr(s"C$code"), cstr(s"M$message"), Array[Byte](0))

  def notice(message: String): Array[Byte] = msg('N', fields("NOTICE", "00000", message))
  def error(message: String, code: String = "42000"): Array[Byte] = msg('E', fields("ERROR", code, message))

  val ParseComplete: Array[Byte]  = msg('1', Array.emptyByteArray)
  val BindComplete: Array[Byte]   = msg('2', Array.emptyByteArray)
  val CloseComplete: Array[Byte]  = msg('3', Array.emptyByteArray)
  val NoData: Array[Byte]         = msg('n', Array.emptyByteArray)
  val NoParameters: Array[Byte]   = msg('t', int2(0))
  val AuthenticationOk: Array[Byte] = msg('R', int4(0))
  val BackendKey: Array[Byte]     = msg('K', concat(int4(1234), int4(5678)))

  val LoginSettings: Array[Byte] = concat(
    Seq("server_version" -> "16.4", "client_encoding" -> "UTF8", "DateStyle" -> "ISO, MDY", "standard_conforming_strings" -> "on",
      "integer_datetimes" -> "on", "TimeZone" -> "UTC").map { case (k, v) => setting(k, v) }: _*)
}
