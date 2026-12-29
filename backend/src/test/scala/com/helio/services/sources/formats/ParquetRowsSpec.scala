package com.helio.services.sources.formats

import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-578 D6 values and D10 fixtures, through `ObjectFormatParser.parse` with a real child JVM. */
class ParquetRowsSpec extends AnyWordSpec with Matchers {

  import ParquetTestSupport.{fixture, settings}

  private def parse(name: String, caps: Caps = Caps.Default) = ObjectFormatParser.parse(fixture(name), ObjectFormat.Parquet, caps, settings)
  private def left(r: Either[String, Vector[JsValue]]): String = { r.isLeft shouldBe true; r.left.toOption.get }
  private def n(s: String): JsNumber = JsNumber(BigDecimal(s))

  private val expectedTypes: Vector[JsValue] = Vector(
    JsObject(
      "name" -> JsString("alice"), "id" -> n("1"), "small" -> n("10"), "score" -> n("1.5"), "ratio" -> n("0.5"),
      "active" -> JsBoolean(true), "d" -> JsString("2026-01-02"), "ts_utc" -> JsString("2026-01-02T03:04:05.123Z"),
      "ts_local" -> JsString("2026-01-02T03:04:05.123456"), "price" -> n("12.50"), "raw" -> JsString("AAE="),
      "tags" -> JsArray(JsString("a"), JsString("b")), "attrs" -> JsObject("k" -> n("1")),
      "addr" -> JsObject("city" -> JsString("X"), "zip" -> n("1")), "weird" -> JsString("NaN")
    ),
    JsObject(
      "name" -> JsNull, "id" -> n("2"), "small" -> JsNull, "score" -> JsNull, "ratio" -> n("0.25"),
      "active" -> JsBoolean(false), "d" -> JsNull, "ts_utc" -> JsNull, "ts_local" -> JsNull, "price" -> JsNull,
      "raw" -> JsNull, "tags" -> JsArray(), "attrs" -> JsObject(), "addr" -> JsNull, "weird" -> JsString("Infinity")
    ),
    JsObject(
      "name" -> JsString("dée"), "id" -> n("3"), "small" -> n("30"), "score" -> n("3.25"), "ratio" -> JsNull,
      "active" -> JsNull, "d" -> JsString("1999-12-31"), "ts_utc" -> JsString("2020-02-29T00:00:00Z"),
      "ts_local" -> JsString("2020-02-29T00:00:00"), "price" -> n("3.05"), "raw" -> JsString("aGk="),
      "tags" -> JsNull, "attrs" -> JsNull, "addr" -> JsObject("city" -> JsString("Z"), "zip" -> JsNull), "weird" -> n("1.0")
    )
  )

  private val expectedV: Vector[JsValue] = Vector(
    JsObject("id" -> n("1"), "flag" -> JsBoolean(true), "note" -> JsString("x"), "nested" -> JsObject("a" -> JsObject("b" -> n("1")))),
    JsObject("id" -> n("2"), "flag" -> JsNull, "note" -> JsString("y"), "nested" -> JsObject("a" -> JsNull)),
    JsObject("id" -> n("3"), "flag" -> JsBoolean(false), "note" -> JsNull, "nested" -> JsNull),
    JsObject("id" -> n("4"), "flag" -> JsBoolean(true), "note" -> JsString("z"), "nested" -> JsObject("a" -> JsObject("b" -> JsNull)))
  )

  "Parquet rows" should {

    // lz4 (Hadoop's codec, needs lz4-java) and lz4_raw (aircompressor) are rewrites of types_none, see hel578/README.md (HEL-2309)
    for (codec <- Seq("none", "snappy", "gzip", "zstd", "lz4", "lz4_raw")) {
      s"map every value type from a $codec file" in {
        parse(s"types_$codec.parquet") shouldBe Right(expectedTypes)
      }
    }

    "read version 1 and version 2 data pages into the same rows, with boolean and nested optional columns" in {
      parse("v1_snappy.parquet") shouldBe Right(expectedV)
      parse("v2_snappy.parquet") shouldBe Right(expectedV)
    }

    "read delta-encoded columns" in {
      parse("delta.parquet") shouldBe Right(Vector(
        ("100", "alpha"), ("101", "alphabet"), ("103", "alpine"), ("106", "beta"), ("110", "betamax")
      ).map { case (num, s) => JsObject("n" -> n(num), "s" -> JsString(s)) })
    }

    "refuse a brotli file as an unsupported feature" in {
      left(parse("types_brotli.parquet")) should (include("Parquet") and include("not supported"))
    }

    "refuse an encrypted file, with an encrypted footer or with a plaintext footer, as an unsupported feature" in {
      for (name <- Seq("enc_footer.parquet", "enc_plain_footer.parquet"))
        withClue(name) {
          // the child's own exit code (a footer the parent refused before starting it would also be a Left, so look at the child)
          ParquetChildProcess.launch(fixture(name), ParquetRows.childArgs(Caps.Default), Caps.Default.maxChildOutputBytes, settings) match {
            case ParquetChildProcess.Exited(code, _) => code shouldBe ParquetChildMain.ExitUnsupported
            case other                               => fail(s"child outcome $other")
          }
          left(parse(name)) should (include("Parquet") and include("not supported"))
        }
    }

    "refuse a truncated file and arbitrary bytes as not a valid Parquet file" in {
      left(parse("truncated.parquet")) should include("not a valid Parquet file")
      left(ObjectFormatParser.parse("hello, this is not parquet".getBytes("UTF-8"), ObjectFormat.Parquet, Caps.Default, settings)) should include("not a valid Parquet file")
    }

    "reject non-Parquet bytes and a bad footer length before starting any process" in {
      val noJava = settings.copy(javaCommand = "/nonexistent/java")
      for (bytes <- Seq(Array.emptyByteArray, "PAR1".getBytes("UTF-8"), ("PAR1" + "x" * 20 + "PAR1").getBytes("UTF-8"),
             "PAR1xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx".getBytes("UTF-8"))) {
        left(ObjectFormatParser.parse(bytes, ObjectFormat.Parquet, Caps.Default, noJava)) should include("not a valid Parquet file")
      }
      // a footer length field larger than the input
      val forged = "PAR1".getBytes("UTF-8") ++ Array.fill(8)(0.toByte) ++ Array[Byte](0xff.toByte, 0xff.toByte, 0xff.toByte, 0x7f) ++ "PAR1".getBytes("UTF-8")
      left(ObjectFormatParser.parse(forged, ObjectFormat.Parquet, Caps.Default, noJava)) should include("not a valid Parquet file")
    }

    "give a curated error, not a crash, when the child cannot be started" in {
      val m = left(ObjectFormatParser.parse(fixture("types_none.parquet"), ObjectFormat.Parquet, Caps.Default, settings.copy(javaCommand = "/nonexistent/java")))
      m should include("could not be read")
    }

    "never trust the output of a child that did not exit 0, however well-formed it looks" in {
      val bytes = fixture("types_none.parquet")
      val child = ParquetTestSupport.settingsFor("com.helio.services.sources.formats.ExitCodeChild")
      ObjectFormatParser.parse(bytes, ObjectFormat.Parquet, Caps.Default, child.copy(extraJvmFlags = Seq("-Dtest.exit=0"))) shouldBe Right(Vector.empty)
      left(ObjectFormatParser.parse(bytes, ObjectFormat.Parquet, Caps.Default, child.copy(extraJvmFlags = Seq("-Dtest.exit=5")))) should include("could not be read")
      left(ObjectFormatParser.parse(bytes, ObjectFormat.Parquet, Caps.Default, child.copy(extraJvmFlags = Seq("-Dtest.exit=134")))) should include("could not be read")
    }

    "refuse more rows than the row cap, from the footer, with the limits message" in {
      val caps = Caps.Default.copy(maxRows = 1999)
      left(parse("rows2000.parquet", caps)) shouldBe ObjectFormatLimits.message(ObjectFormat.Parquet, caps)
      parse("rows2000.parquet", Caps.Default.copy(maxRows = 2000)).map(_.size) shouldBe Right(2000)
    }

    "refuse more cells (rows x columns) than the cell cap" in {
      val caps = Caps.Default.copy(maxCells = 44)
      left(parse("types_none.parquet", caps)) shouldBe ObjectFormatLimits.message(ObjectFormat.Parquet, caps)
    }

    "refuse a file whose output holds more JSON values than the value budget" in {
      val caps = Caps.Default.copy(maxJsonValues = 20)
      left(parse("types_none.parquet", caps)) shouldBe ObjectFormatLimits.message(ObjectFormat.Parquet, caps)
    }

    "refuse a file whose child output passes the output cap, and stop the child" in {
      val caps = Caps.Default.copy(maxChildOutputBytes = 100)
      left(parse("types_none.parquet", caps)) shouldBe ObjectFormatLimits.message(ObjectFormat.Parquet, caps)
    }

    "refuse a Parquet object over the byte cap without starting a process" in {
      val caps = Caps.Default.copy(maxBytes = 100)
      left(ObjectFormatParser.parse(fixture("types_none.parquet"), ObjectFormat.Parquet, caps, settings.copy(javaCommand = "/nonexistent/java"))) shouldBe
        ObjectFormatLimits.message(ObjectFormat.Parquet, caps)
    }
  }
}
