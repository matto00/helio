package com.helio.services.sources.formats

import org.apache.parquet.example.data.Group
import org.apache.parquet.schema.LogicalTypeAnnotation._
import org.apache.parquet.schema.{GroupType, PrimitiveType, Type}
import org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName

import java.math.{BigDecimal => JBigDecimal, BigInteger}
import java.nio.charset.StandardCharsets
import java.time.format.DateTimeFormatter
import java.time.{Instant, LocalDate, LocalDateTime, ZoneOffset}
import java.util.Base64

/** HEL-578 D6 "Values": one Parquet record (a `GroupRecordConverter` `Group`) written as one JSON object into a
 *  `StringBuilder`. Runs only in the child JVM. BINARY with STRING/ENUM/JSON is a string, other BINARY/FIXED is base64;
 *  DATE is an ISO date; INT96 and UTC timestamps are ISO-8601 with `Z`, local timestamps ISO-8601 with no zone;
 *  FLOAT/DOUBLE NaN and infinities are strings; DECIMAL is an exact number; LIST is an array, MAP an object with string
 *  keys, other groups objects; a missing optional is null. */
private[formats] object ParquetRowJson {

  def writeRecord(g: Group, sb: StringBuilder): Unit = writeObject(g, g.getType, sb)

  private def writeObject(g: Group, gt: GroupType, sb: StringBuilder): Unit = {
    sb.append('{')
    var i = 0
    while (i < gt.getFieldCount) {
      if (i > 0) sb.append(',')
      quote(gt.getFieldName(i), sb); sb.append(':')
      writeField(g, i, sb)
      i += 1
    }
    sb.append('}')
  }

  /** Field `i` of `g`: a repeated field is an array, an absent optional is null. */
  private def writeField(g: Group, i: Int, sb: StringBuilder): Unit = {
    val ft = g.getType.getType(i)
    val n  = g.getFieldRepetitionCount(i)
    if (ft.isRepetition(Type.Repetition.REPEATED)) {
      sb.append('[')
      var j = 0
      while (j < n) { if (j > 0) sb.append(','); writeElement(g, i, j, sb); j += 1 }
      sb.append(']')
    } else if (n == 0) sb.append("null")
    else writeElement(g, i, 0, sb)
  }

  private def writeElement(g: Group, i: Int, j: Int, sb: StringBuilder): Unit = {
    val ft = g.getType.getType(i)
    if (ft.isPrimitive) writePrimitive(g, i, j, ft.asPrimitiveType, sb) else writeGroup(g.getGroup(i, j), ft.asGroupType, sb)
  }

  private def writeGroup(g: Group, gt: GroupType, sb: StringBuilder): Unit = gt.getLogicalTypeAnnotation match {
    case _: ListLogicalTypeAnnotation                                  => writeList(g, gt, sb)
    case _: MapLogicalTypeAnnotation | _: MapKeyValueTypeAnnotation    => writeMap(g, sb)
    case _                                                             => writeObject(g, gt, sb)
  }

  private def writeList(g: Group, gt: GroupType, sb: StringBuilder): Unit = {
    sb.append('[')
    if (gt.getFieldCount > 0) {
      val repeated = gt.getType(0)
      val n        = g.getFieldRepetitionCount(0)
      var j        = 0
      while (j < n) {
        if (j > 0) sb.append(',')
        if (repeated.isPrimitive) writePrimitive(g, 0, j, repeated.asPrimitiveType, sb)
        else {
          val item = g.getGroup(0, j)
          val rt   = repeated.asGroupType
          // the 3-level form wraps each element in a one-field group; a legacy 2-level struct element does not
          if (rt.getFieldCount == 1 && rt.getName != "array" && !rt.getName.endsWith("_tuple")) writeField(item, 0, sb)
          else writeGroup(item, rt, sb)
        }
        j += 1
      }
    }
    sb.append(']')
  }

  private def writeMap(g: Group, sb: StringBuilder): Unit = {
    sb.append('{')
    val n = if (g.getType.getFieldCount > 0) g.getFieldRepetitionCount(0) else 0
    var j = 0
    while (j < n) {
      val kv = g.getGroup(0, j)
      if (j > 0) sb.append(',')
      val key = new StringBuilder
      if (kv.getFieldRepetitionCount(0) == 0) key.append("\"\"") else writePrimitive(kv, 0, 0, kv.getType.getType(0).asPrimitiveType, key)
      if (key.nonEmpty && key.charAt(0) == '"') sb.append(key) else quote(key.toString, sb)
      sb.append(':')
      if (kv.getType.getFieldCount > 1) writeField(kv, 1, sb) else sb.append("null")
      j += 1
    }
    sb.append('}')
  }

  private val IsoLocalDateTime = DateTimeFormatter.ISO_LOCAL_DATE_TIME

  private def writePrimitive(g: Group, i: Int, j: Int, pt: PrimitiveType, sb: StringBuilder): Unit = {
    val ann = pt.getLogicalTypeAnnotation
    pt.getPrimitiveTypeName match {
      case PrimitiveTypeName.BOOLEAN => sb.append(g.getBoolean(i, j))
      case PrimitiveTypeName.INT32 =>
        val v = g.getInteger(i, j)
        ann match {
          case _: DateLogicalTypeAnnotation       => quote(LocalDate.ofEpochDay(v.toLong).toString, sb)
          case d: DecimalLogicalTypeAnnotation    => sb.append(new JBigDecimal(BigInteger.valueOf(v.toLong), d.getScale).toPlainString)
          case n: IntLogicalTypeAnnotation if !n.isSigned => sb.append(Integer.toUnsignedLong(v))
          case _                                  => sb.append(v)
        }
      case PrimitiveTypeName.INT64 =>
        val v = g.getLong(i, j)
        ann match {
          case t: TimestampLogicalTypeAnnotation => quote(timestamp(v, t), sb)
          case d: DecimalLogicalTypeAnnotation   => sb.append(new JBigDecimal(BigInteger.valueOf(v), d.getScale).toPlainString)
          case n: IntLogicalTypeAnnotation if !n.isSigned => sb.append(java.lang.Long.toUnsignedString(v))
          case _                                 => sb.append(v)
        }
      case PrimitiveTypeName.INT96 =>
        val b     = g.getInt96(i, j).getBytes
        val buf   = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val nanos = buf.getLong
        val julian = buf.getInt
        val epochDay = julian.toLong - 2440588L
        quote(DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochSecond(epochDay * 86400L, nanos)), sb)
      case PrimitiveTypeName.FLOAT  => number(g.getFloat(i, j).toDouble, java.lang.Float.toString(g.getFloat(i, j)), sb)
      case PrimitiveTypeName.DOUBLE => number(g.getDouble(i, j), java.lang.Double.toString(g.getDouble(i, j)), sb)
      case _ => // BINARY, FIXED_LEN_BYTE_ARRAY
        val bytes = g.getBinary(i, j).getBytes
        ann match {
          case _: StringLogicalTypeAnnotation | _: EnumLogicalTypeAnnotation | _: JsonLogicalTypeAnnotation =>
            quote(new String(bytes, StandardCharsets.UTF_8), sb)
          case d: DecimalLogicalTypeAnnotation => sb.append(new JBigDecimal(new BigInteger(bytes), d.getScale).toPlainString)
          case _                               => quote(Base64.getEncoder.encodeToString(bytes), sb)
        }
    }
  }

  private def number(d: Double, text: String, sb: StringBuilder): Unit =
    if (d.isNaN) sb.append("\"NaN\"")
    else if (d.isPosInfinity) sb.append("\"Infinity\"")
    else if (d.isNegInfinity) sb.append("\"-Infinity\"")
    else sb.append(text)

  /** ISO-8601; `Z` only when the file says the time is UTC (`isAdjustedToUTC`), otherwise a local date-time. */
  private def timestamp(v: Long, t: TimestampLogicalTypeAnnotation): String = {
    val perSecond = t.getUnit match {
      case TimeUnit.MILLIS => 1000L
      case TimeUnit.MICROS => 1000000L
      case _               => 1000000000L
    }
    val nanosPerUnit = 1000000000L / perSecond
    val seconds      = Math.floorDiv(v, perSecond)
    val nanos        = Math.floorMod(v, perSecond) * nanosPerUnit
    if (t.isAdjustedToUTC) DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochSecond(seconds, nanos))
    else IsoLocalDateTime.format(LocalDateTime.ofEpochSecond(seconds, nanos.toInt, ZoneOffset.UTC))
  }

  private[formats] def quote(s: String, sb: StringBuilder): Unit = {
    sb.append('"')
    var i = 0
    while (i < s.length) {
      val c = s.charAt(i)
      c match {
        case '"'  => sb.append("\\\"")
        case '\\' => sb.append("\\\\")
        case '\n' => sb.append("\\n")
        case '\r' => sb.append("\\r")
        case '\t' => sb.append("\\t")
        case _ if c < ' ' => sb.append(f"\\u${c.toInt}%04x")
        case _ => sb.append(c)
      }
      i += 1
    }
    sb.append('"')
  }
}
