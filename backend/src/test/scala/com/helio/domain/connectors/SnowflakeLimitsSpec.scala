package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpResponse}
import org.apache.pekko.http.scaladsl.model.headers.{HttpEncodings, `Content-Encoding`}
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPOutputStream
import scala.concurrent.duration._

/** HEL-542 D3: rows and bytes are limited before rows are built, and nothing enormous is ever held: each case checks how much was read and held,
 *  not only the message. */
class SnowflakeLimitsSpec extends AnyWordSpec with Matchers with SnowflakeDriverSupport {

  private val Mb = 1024L * 1024L

  private def head(handle: String, cols: Seq[JsObject], partitions: Int = 1): String = resultBody(handle, cols, Nil, partitions).dropRight("[]}".length)

  private def text(n: Int): Seq[JsObject] = (1 to n).map(i => column(s"C$i", "text"))

  /** These reads move hundreds of megabytes: none of them is about the deadline, so none runs against the default one. */
  private val Patient = 2.minutes

  private def released(d: TestDriver): Unit = {
    eventually(d.pools.held == ((0L, 0, 0L)))
    d.pools.held shouldBe ((0L, 0, 0L))
  }

  "the default limits" should {
    "be the ones of the design" in {
      SnowflakeLimits.Default shouldBe SnowflakeLimits(replyBytes = 256 * Mb, heldBytes = 192 * Mb, cellChars = 4000000, earlyRowBytes = 8 * Mb)
    }
  }

  "one giant value" should {
    "be refused after about 4,000,000 characters, the rest left unread" in {
      val produced = new AtomicLong()
      val piece    = ByteString("a" * (64 * 1024))
      reset(standard(s =>
        if (s.isExplain) result(s.handle)
        else streamed(() => Iterator.single(ByteString(head(s.handle, text(1)) + "[[\"")) ++ Iterator.fill(4800)(piece) ++ Iterator.single(ByteString("\"]]}")), produced)
      ))
      val d = new TestDriver(total = Patient)
      run(d) shouldBe Left(SnowflakeMessages.ValueMessage)
      SourceReadLimits.isLimitError(SnowflakeMessages.ValueMessage) shouldBe true
      d.meter.replyBytes should (be >= 4000000L and be < 6 * Mb)
      d.meter.largestPiece should be <= 64 * 1024
      d.kept.countedBytes should be < Mb
      Thread.sleep(500)
      produced.get should be < 60 * Mb
      released(d)
    }
  }

  "a small gzip part that expands past 256 MiB" should {
    "be refused at the total, having held one piece" in {
      val zeros = Array.fill[Byte](1024 * 1024)(' ')
      val out   = new ByteArrayOutputStream()
      val gz    = new GZIPOutputStream(out)
      gz.write("""{"data":[""".getBytes(StandardCharsets.UTF_8))
      (1 to 300).foreach(_ => gz.write(zeros))
      gz.write("]}".getBytes(StandardCharsets.UTF_8))
      gz.close()
      val bomb = out.toByteArray
      bomb.length should be < 400 * 1024
      reset(standard(s =>
        if (s.partition.isDefined) HttpResponse(headers = List(`Content-Encoding`(HttpEncodings.gzip)), entity = HttpEntity(ContentTypes.`application/json`, bomb))
        else result(s.handle, partitions = 2)
      ))
      val d = new TestDriver(total = Patient)
      run(d) shouldBe Left(SnowflakeMessages.ReplyMessage)
      SourceReadLimits.isLimitError(SnowflakeMessages.ReplyMessage) shouldBe true
      d.meter.replyBytes should (be > 256 * Mb and be <= 256 * Mb + 64 * 1024)
      d.meter.largestPiece should be <= 64 * 1024
      released(d)
    }
  }

  "the reply total" should {
    "count every part and every status reply together" in {
      val padding = " " * 3000
      reset(standard(s => jsonReply(padding + s.partition.fold(resultBody(s.handle, idName, someRows(0, 1), partitions = 9))(_ => s"""{"data":${rowsJson(someRows(1, 1))}}"""))))
      val d = new TestDriver(total = Patient, limits = SnowflakeLimits.Default.copy(replyBytes = 20000))
      run(d) shouldBe Left(SnowflakeMessages.ReplyMessage)
      seenList.flatMap(_.partition).size should (be >= 1 and be < 8)
      released(d)
    }
  }

  "a row of many large values" should {
    "stop part way through the row, under the total, before its last value is read" in {
      val produced = new AtomicLong()
      val cell     = ByteString("\"" + "a" * 3900000 + "\"")
      reset(standard(s =>
        if (s.isExplain) result(s.handle)
        else streamed(
          () => Iterator.single(ByteString(head(s.handle, text(100)) + "[[")) ++
            (0 until 100).iterator.flatMap(i => cell.grouped(65536).toVector ++ Vector(ByteString(if (i < 99) "," else "]]}"))),
          produced
        )
      ))
      val d = new TestDriver(total = Patient)
      run(d) shouldBe Left(SnowflakeMessages.TotalMessage)
      SourceReadLimits.isLimitError(SnowflakeMessages.TotalMessage) shouldBe true
      d.kept.countedBytes should (be > 150 * Mb and be <= 192 * Mb)
      d.meter.replyBytes should be < 220 * Mb
      d.kept.size shouldBe 0
      released(d)
    }
  }

  "rows that pass the total across parts" should {
    "fail the read and ask for no further part" in {
      val rows = Seq.fill(20)(Seq(Some("1"), Some("x" * 2000)))
      reset(standard(s => s.partition.fold(result(s.handle, rows = rows, partitions = 10))(_ => jsonReply(s"""{"data":${rowsJson(rows)}}"""))))
      // A part of 20 such rows is priced at about 55 KB: two fit, the third passes.
      val d = new TestDriver(total = Patient, limits = SnowflakeLimits.Default.copy(heldBytes = 150 * 1024))
      run(d, max = 1000) shouldBe Left(SnowflakeMessages.TotalMessage)
      seenList.flatMap(_.partition) shouldBe List(1, 2)
      d.kept.countedBytes should (be > 100L * 1024 and be <= 150L * 1024)
      released(d)
    }
  }

  "a partition over 8 MiB expanded" should {
    "return its rows in order up to the row cap" in {
      val rows = (0 until 3000).map(i => Seq(Some(i.toString), Some("y" * 4000)))
      val part = s"""{"data":${rowsJson(rows)}}""".getBytes(StandardCharsets.UTF_8)
      part.length should be > 8 * 1024 * 1024
      reset(standard(s => s.partition.fold(result(s.handle, rows = someRows(-1, 1), partitions = 2))(_ => gzipped(gzip(part)))))
      val d   = new TestDriver(total = Patient)
      val out = run(d, cfg(rowCap = Some(2500)), max = 2500).toOption.get
      out.rows.map(_.asJsObject.fields("ID")) shouldBe (-1 +: (0 until 2499)).map(JsNumber(_)).toVector
      out.truncated shouldBe true
      released(d)
    }

    "be read unchanged when it is not compressed" in {
      val rows = (0 until 3000).map(i => Seq(Some(i.toString), Some("y" * 4000)))
      reset(standard(s => s.partition.fold(result(s.handle, rows = someRows(-1, 1), partitions = 2))(_ => jsonReply(s"""{"data":${rowsJson(rows)}}"""))))
      run(new TestDriver(total = Patient), cfg(rowCap = Some(2500)), max = 2500).map(_.rows.size) shouldBe Right(2500)
    }
  }

  "a full rows pool" should {
    "refuse the read busy, part way through its rows, and keep nothing" in {
      reset(standard(s => result(s.handle, rows = Seq.fill(11)(Seq(Some("1"), Some("z" * 20000))))))
      val d = new TestDriver(total = Patient)
      // Room for the claim of a 10-row read (about 90 KB), not for its rows.
      d.pools.rows.tryGrow(d.pools.rows.capacity - 100 * 1024) shouldBe true
      run(d, max = 10) shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      submits should have size 2
      d.kept.countedBytes should (be > 0L and be <= 100L * 1024)
      eventually(d.pools.rows.inUse == d.pools.rows.capacity - 100 * 1024) shouldBe true
    }
  }

  "a fifth request of one owner" should {
    "be refused busy without being sent" in {
      reset(standard())
      val d = new TestDriver(total = Patient)
      (1 to 4).foreach(_ => await(d.pools.slots.acquire(caller.id.value, 1.second).future) shouldBe true)
      run(d) shouldBe Left(SourceReadLimits.PerPrincipalBusyMessage)
      seenList shouldBe empty
    }
  }
}
