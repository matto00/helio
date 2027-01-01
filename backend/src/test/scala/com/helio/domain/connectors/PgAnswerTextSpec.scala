package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.ByteArrayOutputStream
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}

import PgWire._

/** HEL-2346: what the row being turned into text is counted at. A cell over the mark that is ASCII throughout costs its own size; every
 *  other cell five times that. The stream is driven directly, with a mark of 100 bytes. */
class PgAnswerTextSpec extends AnyWordSpec with Matchers with PgAnswerStreamSupport {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private val Mark = 100
  private val Wide = PgAnswerTotals(messageBytes = 100000, batchBytes = 100000, rowCostBytes = 100000, keptBytes = 1000000)
  private val small = PgAnswerLimits(read = Wide, other = Wide, numberBytes = 0, leastBufferBytes = 8192, asciiMarkBytes = Mark)

  /** What the one row of `cells` adds as text, the answer arriving in `parts` of the sizes given (the rest in one). */
  private def textOf(cells: Seq[Array[Byte]], parts: Seq[Int] = Nil): Long = {
    val answer = concat(ParseComplete, BindComplete, rowDescription(cells.indices.map(i => column(s"c$i")): _*),
      row(cells.map(cell): _*), msg('s', Array.emptyByteArray), ready('T'))
    var rest = answer
    val split = parts.map { size =>
      val part = rest.take(size)
      rest = rest.drop(size)
      part
    } :+ rest
    val pool    = new WeightedReadPool(1000000)
    val account = Await.result(new RowsHold(pool, ClaimBudget.perClaim(100.millis)).claimAndOpen(1000), 5.seconds).get
    val stream  = new PgAnswerStream(new Parts(Login +: split), small, plain = false)
    val out     = stream.watching(new ByteArrayOutputStream())
    drain(stream, Login.length)
    stream.charged(account, 1000, 1000000) {
      out.write(StatementRequest)
      drain(stream) shouldBe answer
      val with_ = stream.heldBytes
      out.write(FetchRequest) // the text is gone when more rows are asked for
      with_ - stream.heldBytes
    }
  }

  private def ascii(length: Int): Array[Byte] = Array.fill[Byte](length)('a')

  /** ASCII but for the byte at `at`. */
  private def but(length: Int, at: Int): Array[Byte] = ascii(length).updated(at, 0xc3.toByte)

  /** Where the cells of a one-cell answer start: the split tests cut around a byte of the cell. */
  private val Start = concat(ParseComplete, BindComplete, rowDescription(column("c0"))).length + 11

  "A cell over the mark" should {
    "cost its size when it is ASCII throughout" in {
      textOf(Seq(ascii(2000))) shouldBe 2000L
    }

    "cost five times its size with one other byte at its start, in its middle or at its very end" in {
      Seq(0, 1000, 1999).foreach(at => textOf(Seq(but(2000, at))) shouldBe 10000L)
    }

    "be looked through however it is split" in {
      val cell = 300
      Seq(0, 150, cell - 1).foreach { at =>
        Seq(Start + at - 1, Start + at, Start + at + 1).foreach { cut =>
          textOf(Seq(but(cell, at)), Seq(cut)) shouldBe 1500L
          textOf(Seq(ascii(cell)), Seq(cut)) shouldBe 300L
        }
        textOf(Seq(but(cell, at)), Seq.fill(Start + cell)(1)) shouldBe 1500L
      }
      textOf(Seq(ascii(cell)), Seq.fill(Start + cell)(1)) shouldBe 300L
    }
  }

  "A cell of the mark's size or less" should {
    "cost five times its size, ASCII or not" in {
      textOf(Seq(ascii(Mark))) shouldBe 5L * Mark
      textOf(Seq(ascii(Mark + 1))) shouldBe Mark + 1L
      textOf(Seq(ascii(7))) shouldBe 35L
    }
  }

  "A row of several cells" should {
    "cost every cell's string and the passing copies of one" in {
      // Strings: 2,000 (ASCII) + 2 x 600 + 2 x 50. Copies: the most of 0, 3 x 600 and 3 x 50.
      textOf(Seq(ascii(2000), but(600, 5), ascii(50))) shouldBe 2000L + 1200 + 100 + 1800
    }
  }
}
