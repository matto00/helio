package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.IOException
import java.sql.SQLException

import PgWire._

/** HEL-2346: the totals an answer is held to, and which requests they come from, with small limits. */
class PgAnswerTotalsSpec extends AnyWordSpec with Matchers with PgAnswerStreamSupport {

  private val Done        = command("SELECT 1")
  private val Description = rowDescription(column("v"), column("n", oid = Int4Oid))
  private val Empty       = Array.emptyByteArray

  private def int1(values: Int*): Array[Byte] = values.map(_.toByte).toArray

  "The totals" should {

    def rowsOf(bytes: Int, count: Int) = concat(Array.fill(count)(row(text("a" * bytes))) :+ Done :+ ready(): _*)

    "hold one batch's cells to the fetch limit, with the state and words the reader maps" in {
      passes(concat(rowsOf(1000, 4)))
      refused(rowsOf(1000, 5), "a batch over its limit")
      refused(rowsOf(600, 2), "a batch over its limit", reading = false)
      val (stream, out) = loggedIn(Seq(rowsOf(1000, 5)))
      out.write(StatementRequest)
      val failure = intercept[IOException](stream.statement(drain(stream)))
      failure.getCause match {
        case cause: SQLException =>
          cause.getSQLState shouldBe "08S01"
          cause.getMessage should include("maxResultBuffer")
        case other => fail(s"unexpected cause $other")
      }
    }

    "count rows and columns even when they are empty" in {
      def empty(count: Int) = concat(Array.fill(count)(row()) :+ Done :+ ready(): _*)
      passes(empty(31), reading = false)
      refused(empty(32), "a batch over its limit", reading = false)
      refused(concat(msg('D', concat(int2(70) +: Seq.fill(70)(NullCell): _*)), Done, ready()), "a batch over its limit", reading = false)
    }

    "start a batch again at each ready-for-query" in {
      val batch = concat(row(text("a" * 900)), Done, ready())
      val (stream, out) = loggedIn(Seq(batch, batch, batch))
      (1 to 3).foreach { _ =>
        out.write(SimpleRequest)
        drain(stream, batch.length) shouldBe batch
      }
    }

    "hold kept messages to their total" in {
      val results = concat(Array.fill(30)(Done) :+ ready(): _*)
      refused(results, "kept messages over their limit")
      refused(concat(Array.fill(15)(Done) :+ ready(): _*), "kept messages over their limit", reading = false)
      passes(concat(Array.fill(15)(Done) :+ ready(): _*))
      refused(concat(Array.fill(30)(error("e" * 100)) :+ ready(): _*), "kept messages over their limit")
    }

    "keep the kept total over a paused answer, and start it again at a finished one" in {
      val paused   = concat(Array.fill(14)(Done) :+ msg('s', Empty) :+ ready(): _*)
      val finished = concat(Array.fill(14)(Done) :+ ready(): _*)
      def twice(first: Array[Byte]) = {
        val (stream, out) = loggedIn(Seq(first, finished))
        stream.statement {
          out.write(StatementRequest)
          drain(stream, first.length)
          out.write(FetchRequest)
          drain(stream)
        }
      }
      twice(finished) shouldBe finished
      intercept[IOException](twice(paused)).getMessage should include("kept messages")
    }

    "start the kept total again with each statement, also after one that stopped while paused" in {
      // A read that stops at its row cap leaves its last answer paused.
      val paused = concat(Array.fill(10)(Done) :+ msg('s', Empty) :+ ready(): _*)
      val (stream, out) = loggedIn(Seq.fill(6)(paused))
      (1 to 6).foreach { _ =>
        stream.statement {
          out.write(StatementRequest)
          drain(stream, paused.length) shouldBe paused
        }
      }
    }

    "charge a setting when it is new or longer only" in {
      val same = concat(Array.fill(40)(setting("TimeZone", "UTC")) :+ ready(): _*)
      passes(same, reading = false)
      refused(concat((1 to 6).map(i => setting(s"name$i", "v")) :+ ready(): _*), "settings over their limit")
      refused(concat((1 to 6).map(i => setting("name", "v" * i)) :+ ready(): _*), "settings over their limit")
    }
  }

  "The requests" should {

    "allow only settings, notices, notifications and errors when none is open" in {
      val (stream, _) = loggedIn(Seq(concat(setting("a", "b"), error("stop"))))
      drain(stream) shouldBe concat(setting("a", "b"), error("stop"))
      Seq(Done, ready(), row(), Description, ParseComplete).foreach { unasked =>
        val (other, _) = loggedIn(Seq(unasked))
        intercept[IOException](drain(other)).getMessage should include("nothing asked for")
      }
    }

    "refuse a copy reply" in {
      Seq('G', 'H', 'W').foreach(kind => refused(msg(kind, concat(int1(0), int2(0))), "a copy reply"))
    }

    "give a statement's fetches its limits and column types, and a lookup the small ones" in {
      val first  = concat(Description, row(text("a" * 1200), text("1")), msg('s', Empty), ready())
      val lookup = concat(rowDescription(column("typname")), row(text("a" * 100)), Done, ready())
      def run(third: Array[Byte], second: Array[Byte] = lookup) = {
        val (stream, out) = loggedIn(Seq(first, second, third))
        stream.statement {
          out.write(StatementRequest)
          drain(stream, first.length)
          out.write(StatementRequest)
          drain(stream, second.length)
          out.write(FetchRequest)
          drain(stream)
        }
      }
      val more = concat(row(text("a" * 1200), text("2")), Done, ready())
      run(more) shouldBe more
      intercept[IOException](run(concat(row(text("a"), text("1" * 30)), Done, ready()))).getMessage should include("longer than its type")
      intercept[IOException](run(more, concat(row(text("a" * 1200)), Done, ready()))).getMessage should include("a batch over")
    }
  }
}
