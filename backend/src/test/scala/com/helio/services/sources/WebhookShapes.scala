package com.helio.services.sources

import org.apache.pekko.util.ByteString

import java.util.Base64
import scala.util.Random

/** HEL-604: the delivery shapes at the 2 MiB limit whose memory was measured (`measurements.md`), built the same way every time. */
object WebhookShapes {

  private val Cap = WebhookPayloadReader.MaxBodyBytes

  /** One array of one-digit numbers: the most values, and numbers, per byte. */
  val DensestNumbers: Int = (Cap - 12) / 2
  def densest: ByteString = ByteString("""[{"a":[""" + Array.fill(DensestNumbers)("1").mkString(",") + "]}]")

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
