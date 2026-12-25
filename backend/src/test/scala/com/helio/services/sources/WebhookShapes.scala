package com.helio.services.sources

import org.apache.pekko.util.ByteString

import java.util.Base64
import scala.util.Random

/** HEL-604: the delivery shapes at the 2 MiB limit whose memory was measured (`measurements.md`), built the same way every time. */
object WebhookShapes {

  private val Cap = WebhookPayloadReader.MaxBodyBytes

  /** One array of one-digit numbers: the most values, and numbers, per byte. As one row it is too wide for a run, so it is read in full and
   *  then refused; [[densestRows]] is the densest body that is stored. */
  val DensestNumbers: Int = (Cap - 24) / 2
  def densest: ByteString = ByteString("""[{"a":[""" + Array.fill(DensestNumbers)("1").mkString(",") + "]}]")

  def densestRows: ByteString = {
    val row = """{"a":[""" + Array.fill(DensestNumbers / 2)("1").mkString(",") + "]}"
    ByteString("[" + row + "," + row + "]")
  }

  /** One row holding one string: the whole body in one cell, too wide for a run. */
  def oneString: ByteString = ByteString("""[{"s":"""" + "a" * (Cap - 16) + """"}]""")

  /** One row, just under the width a run takes, holding one string with one character outside Latin-1: every copy of the text is two bytes
   *  a character. */
  def wideCharString: ByteString = ByteString("""[{"s":"""" + "\u20ac" + "a" * 1999980 + """"}]""", "UTF-8")

  /** Many rows that flatten wide: 500 nested fields under a long name, to the size limit (the repeated name text stays under its own limit). */
  def wideRows: ByteString = {
    val row = (0 until 500).map(i => s""""f$i":1""").mkString("{\"" + "p" * 40 + "\":{", ",", "}}")
    ByteString(Vector.fill(Cap / (row.length + 1))(row).mkString("[", ",", "]"))
  }

  /** 10,000 rows of long strings: almost nothing but text. */
  def strings: ByteString = {
    val rng   = new Random(1L)
    val width = (Cap - 10000 * 20) / 10000
    ByteString((0 until 10000).map { i =>
      val bytes = new Array[Byte](width)
      rng.nextBytes(bytes)
      s"""{"id":$i,"v":"${Base64.getEncoder.encodeToString(bytes).take(width)}"}"""
    }.mkString("[", ",", "]"))
  }

  /** 10,000 rows of 29 one-digit fields. */
  def manyKeys: ByteString = {
    val row = (0 until 29).map(i => s""""k$i":1""").mkString("{", ",", "}")
    ByteString(Vector.fill(Cap / (row.length + 1) min 10000)(row).mkString("[", ",", "]"))
  }

  /** Numbers of 99 characters that print longer than they were sent. */
  def longNumbers: ByteString = {
    val number = "1" * 97 + "e9"
    ByteString("""[{"a":[""" + Vector.fill((Cap - 12) / (number.length + 1))(number).mkString(",") + "]}]")
  }

  /** Not at the limit: an everyday delivery, 1,000 rows of eight mixed fields (about 130 KB). */
  def ordinary: ByteString = ByteString((0 until 1000).map { i =>
    s"""{"id":$i,"sku":"SKU-$i-blue","qty":${i % 7},"price":${i % 90}.95,"paid":true,"region":"eu-west","note":"ok","at":"2026-12-25T10:00:00Z"}"""
  }.mkString("[", ",", "]"))

  def all: Vector[(String, ByteString)] =
    Vector("densest numbers" -> densest, "largest strings" -> strings, "many keys" -> manyKeys, "long numbers" -> longNumbers)
}
