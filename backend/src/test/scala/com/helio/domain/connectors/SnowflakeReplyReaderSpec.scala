package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.DataFieldType
import com.helio.testsupport.SameHashNames
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.charset.StandardCharsets

/** HEL-542 D2, D3, D9: the reply reader fed at every chunk split, the documented wire forms of every type, and the limits of one value and of the
 *  rows that arrive before their metadata. */
class SnowflakeReplyReaderSpec extends AnyWordSpec with Matchers {

  private val Mb = 1024L * 1024L

  private def poolAccount(): RowsAccount = new RowsHold(new WeightedReadPool(64 * Mb), ClaimBudget.request()).open(0L)

  private def col(name: String, tpe: String, nullable: Boolean = true, scale: Int = 0): String =
    s"""{"name":"$name","type":"$tpe","nullable":$nullable,"precision":38,"scale":$scale,"length":null}"""

  private def reply(cols: Seq[String], data: String, partitions: Int = 1, extra: String = ""): String = {
    val parts = Seq.fill(partitions)("""{"rowCount":1,"uncompressedSize":10}""").mkString(",")
    s"""{"code":"090001",$extra"statementHandle":"01a2b3c4-0000","resultSetMetaData":{"numRows":1,"format":"jsonv2","rowType":[${cols.mkString(",")}],"partitionInfo":[$parts]},"data":$data}"""
  }

  private case class Read(held: SnowflakeHeldRows, header: Either[String, SnowflakeReply])

  private def read(chunks: Seq[Array[Byte]], want: Int = 100, budget: Long = 192 * Mb, limits: SnowflakeLimits = SnowflakeLimits.Default): Read = {
    val held   = new SnowflakeHeldRows(null, budget, want)
    val reader = new SnowflakeReplyReader(held, limits)
    val fed = chunks.iterator.foldLeft[Either[String, Unit]](Right(())) { (acc, c) =>
      acc.flatMap(_ => if (reader.done) Right(()) else reader.feed(c))
    }
    Read(held, fed.flatMap(_ => reader.finish()))
  }

  private def whole(text: String, want: Int = 100, budget: Long = 192 * Mb, limits: SnowflakeLimits = SnowflakeLimits.Default): Read =
    read(Seq(text.getBytes(StandardCharsets.UTF_8)), want, budget, limits)

  private val allTypes = Seq(
    col("I", "fixed", nullable = false), col("D", "FIXED", scale = 2), col("R", "real"), col("DF", "decfloat"), col("B", "boolean"),
    col("DT", "date"), col("TM", "time", scale = 9), col("LTZ", "timestamp_ltz", scale = 9), col("TZ", "Timestamp_Tz", scale = 9),
    col("NTZ", "timestamp_ntz", scale = 9), col("S", "text"), col("V", "variant"), col("O", "object"), col("A", "array"), col("BIN", "binary")
  )

  private val names = Vector("I", "D", "R", "DF", "B", "DT", "TM", "LTZ", "TZ", "NTZ", "S", "V", "O", "A", "BIN")

  private val row = Seq(
    "\"42\"", "\"-12.50\"", "\"1.5e3\"", "\"3.25\"", "\"true\"", "\"2024-02-29\"", "\"13:05:09.000000000\"",
    "\"2024-02-29T13:05:09.123456789+01:00\"", "\"2024-02-29T13:05:09.000000000Z\"", "\"2024-02-29T13:05:09.500000000\"",
    "\"héllo 😀 \\\"q\\\"\"", "\"{\\\"a\\\":1}\"", "\"{}\"", "\"[1,2]\"", "\"DEADBEEF\""
  ).mkString("[", ",", "]")

  private val nulls = Seq.fill(15)("null").mkString("[", ",", "]")

  private val expected = JsObject(
    "I" -> JsNumber(42), "D" -> JsNumber(BigDecimal("-12.50")), "R" -> JsNumber(BigDecimal("1.5e3")), "DF" -> JsNumber(BigDecimal("3.25")),
    "B" -> JsTrue, "DT" -> JsString("2024-02-29"), "TM" -> JsString("13:05:09"), "LTZ" -> JsString("2024-02-29T12:05:09.123456789Z"),
    "TZ" -> JsString("2024-02-29T13:05:09Z"), "NTZ" -> JsString("2024-02-29T13:05:09.500Z"), "S" -> JsString("héllo 😀 \"q\""),
    "V" -> JsString("{\"a\":1}"), "O" -> JsString("{}"), "A" -> JsString("[1,2]"), "BIN" -> JsString("DEADBEEF")
  )

  "the reply reader" should {
    "read the same rows whatever the chunk split" in {
      val bytes = reply(allTypes, s"[$row,$nulls]", partitions = 3).getBytes(StandardCharsets.UTF_8)
      val cuts  = (1 until bytes.length).map(i => Seq(bytes.take(i), bytes.drop(i))) :+ bytes.toSeq.map(b => Array(b)) :+ Seq(bytes)
      for ((chunks, i) <- cuts.zipWithIndex) withClue(s"split $i: ") {
        val r = read(chunks)
        r.header.map(h => (h.handle, h.code, h.partitions)) shouldBe Right((Some("01a2b3c4-0000"), Some("090001"), Some(3)))
        r.held.snapshot shouldBe Vector(expected, JsObject(expected.fields.map(f => f._1 -> (JsNull: JsValue))))
        r.held.schema.map(_.name) shouldBe names
      }
    }

    "keep the columns in the order of the result" in {
      val r = whole(reply(allTypes, s"[$row]"))
      r.held.snapshot.head.asJsObject.fields.keys.toVector shouldBe r.held.schema.map(_.name)
    }

    "map every type as specified, with nullability" in {
      val schema = SnowflakeTypes.inferredSchema(whole(reply(allTypes, "[]")).held.schema)
      schema.fields.map(_.dataType) shouldBe Seq(
        DataFieldType.IntegerType, DataFieldType.FloatType, DataFieldType.FloatType, DataFieldType.FloatType, DataFieldType.BooleanType,
        DataFieldType.StringType, DataFieldType.StringType, DataFieldType.TimestampType, DataFieldType.TimestampType, DataFieldType.TimestampType,
        DataFieldType.StringType, DataFieldType.StringType, DataFieldType.StringType, DataFieldType.StringType, DataFieldType.StringType
      )
      schema.fields.head.nullable shouldBe false
      schema.fields(1).nullable shouldBe true
    }

    "keep a value in any other form as its text, and turn non-finite and unreadable numbers into null or text" in {
      val cols = Seq(col("I", "fixed"), col("BIG", "fixed"), col("F", "real"), col("T", "timestamp_ltz"), col("N", "timestamp_ntz"), col("TM", "time"), col("DT", "date"), col("B", "boolean"))
      def one(cells: String*) = whole(reply(cols, cells.map(c => "\"" + c + "\"").mkString("[[", ",", "]]"))).held.snapshot.head.asJsObject.fields
      val a = one("9223372036854775807", "123456789012345678901234567890", "NaN", "1709211909.123456789", "Thu, 29 Feb 2024", "25:99", "19782", "1")
      a("I") shouldBe JsNumber(Long.MaxValue)
      a("BIG") shouldBe JsString("123456789012345678901234567890")
      a("F") shouldBe JsNull
      a("T") shouldBe JsString("1709211909.123456789")
      a("N") shouldBe JsString("Thu, 29 Feb 2024")
      a("TM") shouldBe JsString("25:99")
      a("DT") shouldBe JsString("19782")
      a("B") shouldBe JsTrue
      val b = one("1E1000000000", "-1E1000000000", "1E1000000000", "2024-13-40T00:00:00.000000000Z", "2024-02-29T13:05:09.000000000+01:00", "13:05:09.120000000", "2024-02-29", "maybe")
      b("I") shouldBe JsString("1E1000000000")
      b("F") shouldBe JsNull
      b("T") shouldBe JsString("2024-13-40T00:00:00.000000000Z")
      b("N") shouldBe JsString("2024-02-29T13:05:09.000000000+01:00")
      b("TM") shouldBe JsString("13:05:09.12")
      b("B") shouldBe JsString("maybe")
      val c = one("-0", "0", "-inf", "x", "x", "x", "x", "false")
      c("F") shouldBe JsNull
      c("B") shouldBe JsFalse
    }

    "read rows that arrive before their metadata, up to 8 MiB of them" in {
      val meta  = s""""resultSetMetaData":{"rowType":[${col("I", "fixed")}]}"""
      val early = whole(s"""{"data":[["1"],[null]],$meta}""")
      early.header.isRight shouldBe true
      early.held.snapshot shouldBe Vector(JsObject("I" -> JsNumber(1)), JsObject("I" -> JsNull))

      val small = SnowflakeLimits.Default.copy(earlyRowBytes = 100L)
      val many  = Seq.fill(50)("[\"123456789\"]").mkString("[", ",", "]")
      whole(s"""{"data":$many,$meta}""", limits = small).header shouldBe Left(SnowflakeMessages.EarlyRowsMessage)
    }

    "price rows that arrive before their columns as heap, charge them to the rows pool and stop them at 8 MiB" in {
      for (shape <- Seq("[]", "[\"1\"]", "[null]")) withClue(s"rows of $shape: ") {
        val account = poolAccount()
        val reader  = new SnowflakeReplyReader(new SnowflakeHeldRows(account, 192 * Mb, 100), SnowflakeLimits.Default)
        reader.feed("{\"data\":[".getBytes) shouldBe Right(())
        val rows = ((shape + ",") * 1000).getBytes
        var fed  = 0L
        var out: Either[String, Unit] = Right(())
        while (out.isRight && fed < 40 * Mb) { out = reader.feed(rows); fed += rows.length }
        out shouldBe Left(SnowflakeMessages.EarlyRowsMessage)
        // A row costs at least its own objects, over 100 bytes of heap: well under 100,000 rows fit 8 MiB.
        fed should be < 1 * Mb
        account.charged should (be > 7 * Mb and be <= 8 * Mb)
      }
    }

    "give back the early rows' charge once their columns arrive, so a row is charged once either way" in {
      val meta = s""""resultSetMetaData":{"rowType":[${col("A", "text")}]}"""
      val data = """"data":[["x"],["y"]]"""
      def charged(body: String): Long = {
        val account = poolAccount()
        val reader  = new SnowflakeReplyReader(new SnowflakeHeldRows(account, 192 * Mb, 100), SnowflakeLimits.Default)
        reader.feed(body.getBytes).flatMap(_ => reader.finish()).isRight shouldBe true
        account.charged
      }
      charged(s"{$data,$meta}") shouldBe charged(s"{$meta,$data}")
    }

    "fail early rows busy when the rows pool has no room for them" in {
      val account = new RowsHold(new WeightedReadPool(1000L), ClaimBudget.request()).open(0L)
      val reader  = new SnowflakeReplyReader(new SnowflakeHeldRows(account, 192 * Mb, 100), SnowflakeLimits.Default)
      reader.feed(("{\"data\":[" + "[\"1\"]," * 100).getBytes) shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
    }

    "fail a result with rows and no schema at all, two columns of one name, and more than 8 names of one hash code" in {
      whole("""{"data":[["1"]]}""").header shouldBe Left(SnowflakeMessages.NoSchemaMessage)
      whole(reply(Seq(col("A", "text"), col("A", "fixed")), "[]")).header shouldBe Left(SnowflakeMessages.DuplicateColumnMessage)
      whole(reply(SameHashNames.sameHash(9).map(col(_, "text")), "[]")).header shouldBe Left(SourceReadLimits.HeaderSameHashMessage)
    }

    "refuse a row with more or fewer cells than columns" in {
      for (data <- Seq("""[["1"]]""", """[["1","2","3"]]""")) whole(reply(Seq(col("A", "text"), col("B", "text")), data)).header shouldBe Left(SnowflakeMessages.MalformedReply)
    }

    "refuse an incomplete result (391908) and a reply cut before its end" in {
      whole(reply(Seq(col("A", "text")), "[]").replace("090001", "391908")).header shouldBe Left(SnowflakeMessages.IncompleteMessage)
      val cut = reply(Seq(col("A", "text")), """[["abcdef"]]""")
      for (n <- Seq(cut.length / 2, cut.length - 1)) whole(cut.take(n)).header shouldBe Left(SnowflakeMessages.MalformedReply)
      whole("<html>").header shouldBe Left(SnowflakeMessages.MalformedReply)
      whole("[1,2]").header shouldBe Left(SnowflakeMessages.MalformedReply)
    }

    "stop at the wanted row count and leave the rest unread" in {
      val rows = Seq.fill(10)("[\"x\"]").mkString("[", ",", "]")
      val held = new SnowflakeHeldRows(null, 192 * Mb, 3)
      val reader = new SnowflakeReplyReader(held, SnowflakeLimits.Default)
      reader.feed(reply(Seq(col("A", "text")), rows).getBytes(StandardCharsets.UTF_8)) shouldBe Right(())
      reader.done shouldBe true
      held.size shouldBe 3
    }

    "refuse a value of more than 4,000,000 characters while it is still arriving" in {
      val held   = new SnowflakeHeldRows(null, 192 * Mb, 100)
      val reader = new SnowflakeReplyReader(held, SnowflakeLimits.Default)
      reader.feed(s"""{"resultSetMetaData":{"rowType":[${col("A", "text")}]},"data":[[\"""".getBytes) shouldBe Right(())
      val piece = Array.fill[Byte](64 * 1024)('a')
      var fed   = 0L
      var out: Either[String, Unit] = Right(())
      while (out.isRight && fed < 40 * Mb) { out = reader.feed(piece); fed += piece.length }
      out shouldBe Left(SnowflakeMessages.ValueMessage)
      fed should be < 5 * Mb
    }

    "accept a value of exactly 4,000,000 characters and refuse one more" in {
      def of(n: Int) = whole(reply(Seq(col("A", "text")), "[[\"" + ("a" * n) + "\"]]")).header
      of(4000000).isRight shouldBe true
      of(4000001) shouldBe Left(SnowflakeMessages.ValueMessage)
    }

    "stop part way through a row that passes the total, keeping no more than the total" in {
      val cols = (1 to 100).map(i => col(s"C$i", "text"))
      val held = new SnowflakeHeldRows(null, 1 * Mb, 10)
      val reader = new SnowflakeReplyReader(held, SnowflakeLimits.Default)
      reader.feed(s"""{"resultSetMetaData":{"rowType":[${cols.mkString(",")}]},"data":[[""".getBytes) shouldBe Right(())
      val cell = ("\"" + "a" * 100000 + "\",").getBytes
      var cells = 0
      var out: Either[String, Unit] = Right(())
      while (out.isRight && cells < 99) { out = reader.feed(cell); cells += 1 }
      out shouldBe Left(SnowflakeMessages.TotalMessage)
      cells should (be >= 8 and be <= 11)
      held.countedBytes should be <= 1 * Mb
      held.size shouldBe 0
    }

    "price every cell, a null too" in {
      val held = whole(reply(Seq(col("A", "text")), Seq.fill(10)("[null]").mkString("[", ",", "]")), want = 10)
      val one  = whole(reply(Seq(col("A", "text")), "[[null]]"), want = 10)
      held.held.countedBytes - one.held.countedBytes should be >= 9L * 74L
    }
  }
}
