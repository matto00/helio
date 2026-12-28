package com.helio.domain.model

import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.AllocationProbe
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.sql.{Connection, PreparedStatement}
import scala.util.{Random, Try}

/** HEL-2270: through a real `jsonb` column, every value [[StorableJson]] accepts for a dataset cell reads back equal, and the
 *  length it computes is the length Postgres writes. */
class StorableJsonRoundTripSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private var embeddedPostgres: EmbeddedPostgres = _
  private var connection: Connection             = _
  private var statement: PreparedStatement       = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
    connection = embeddedPostgres.getPostgresDatabase.getConnection
    statement = connection.prepareStatement("SELECT (?::jsonb)::text")
  }

  override def afterAll(): Unit = { connection.close(); embeddedPostgres.close() }

  private def stored(value: JsValue): String = {
    statement.setString(1, value.compactPrint)
    val result = statement.executeQuery()
    try { result.next(); result.getString(1) } finally result.close()
  }

  private def accepted(value: JsValue): Boolean = StorableJson.problem(value, StorableJson.numberFits).isEmpty

  private def inObject(value: JsValue): JsValue = JsObject("sizeBytes" -> JsArray(value))

  private def number(text: String): JsNumber = JsNumber(BigDecimal(text))

  private val boundaries: Seq[(String, Boolean)] = Seq(
    "0" -> true, "-0.0" -> true, "0.000" -> true, "0e500" -> true, "0e-398" -> true, "0e-399" -> false, "0e-500" -> false,
    "0e131072" -> true, "0e131073" -> false, "0e2000000000" -> false,
    "1e-398" -> true, "1e-399" -> false, "-1e-397" -> true, "-1e-398" -> false, "1e-500" -> false,
    "5e-324" -> true, "1e308" -> true, "1.7976931348623157e308" -> true, "1.7976931348623158e308" -> true,
    "1.7976931348623159e308" -> false, "-1e309" -> false, "1e309" -> false, "1e399" -> false, "1e400" -> false, "1e500" -> false,
    "1e2000000000" -> false, "1e-2000000000" -> false, "-1e2000000000" -> false,
    ("1." + "3" * 397) -> true, ("1." + "3" * 399) -> false
  )

  "a boundary number" should {
    "be accepted or refused as pinned, alone and inside an object cell, and an accepted one reads back equal" in {
      boundaries.foreach { case (text, expected) =>
        val n = number(text)
        withClue(text.take(40)) {
          accepted(n) shouldBe expected
          accepted(inObject(n)) shouldBe expected
          if (expected) Seq(n, inObject(n)).foreach(v => StoredJson.parse(stored(v)) shouldBe v)
        }
      }
    }

    "have the computed length be the length jsonb writes, and the reader's limit sit exactly there" in {
      boundaries.map(_._1).filterNot(t => t.endsWith("2000000000") || t == "0e131073").foreach { text =>
        val n = number(text)
        withClue(text.take(40))(StorableJson.writtenLength(n.value) shouldBe stored(n).length.toLong)
      }
      StoredJson.parse(stored(number("1e-398"))) shouldBe number("1e-398")
      stored(number("1e-399")).length shouldBe StoredJson.MaxNumberChars + 1
      Try(StoredJson.parse(stored(number("1e-399")))).isFailure shouldBe true
    }
  }

  "generated numbers" should {
    "match jsonb's length, and read back equal when accepted" in {
      val random = new Random(2270L)
      var kept   = 0
      (1 to 4000).foreach { _ =>
        val unscaled = BigInt(random.nextInt(100) + 1, random) * (if (random.nextBoolean()) 1 else -1)
        val n        = JsNumber(BigDecimal(new java.math.BigDecimal(unscaled.bigInteger, random.nextInt(900) - 450)))
        val text     = stored(n)
        withClue(n.value.toString) {
          StorableJson.writtenLength(n.value) shouldBe text.length.toLong
          if (accepted(n)) { StoredJson.parse(text) shouldBe n; kept += 1 }
        }
      }
      info(s"$kept of 4000 generated numbers were accepted")
      kept should be > 1000
    }
  }

  "every BMP code unit, as a string and as an object's name" should {
    "be refused only for U+0000, U+FFFF and surrogates, and read back equal otherwise" in {
      val (kept, refused) = (0 to 0xffff).partition(c => accepted(JsString(s"a${c.toChar}b")))
      refused shouldBe (Seq(0) ++ (0xd800 to 0xdfff) ++ Seq(0xffff))
      refused.foreach(c => accepted(JsObject(s"a${c.toChar}b" -> JsNull)) shouldBe false)
      val strings = JsArray(kept.map(c => JsString(s"a${c.toChar}b")).toVector)
      StoredJson.parse(stored(strings)) shouldBe strings
      val names = JsObject(kept.map(c => s"a${c.toChar}b" -> (JsString(c.toChar.toString): JsValue)).toMap)
      StoredJson.parse(stored(names)) shouldBe names
    }

    "accept a surrogate pair and read it back" in {
      val pair = JsString(new String(Character.toChars(0x1f600)))
      accepted(pair) shouldBe true
      StoredJson.parse(stored(pair)) shouldBe pair
    }
  }

  "a number with an exponent in the billions" should {
    "be refused without building it" in {
      Seq("1e2000000000", "1e-2000000000", "0e-2000000000").foreach { text =>
        val n = BigDecimal(text)
        val (fits, allocated) = AllocationProbe.onThisThread((1 to 1000).forall(_ => !StorableJson.numberFits(n)))
        withClue(text) { fits shouldBe true; allocated should be < 5000000L }
      }
    }
  }
}
