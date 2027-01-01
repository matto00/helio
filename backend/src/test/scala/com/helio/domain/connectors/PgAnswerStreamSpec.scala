package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.{ByteArrayOutputStream, IOException, InputStream}
import java.net.SocketTimeoutException

import PgWire._

/** HEL-2346: each rule the stream holds an answer's stated sizes to, with small limits, however the bytes are split. */
class PgAnswerStreamSpec extends AnyWordSpec with Matchers with PgAnswerStreamSupport {

  private val Done        = command("SELECT 1")
  private val Description = rowDescription(column("v"), column("n", oid = Int4Oid))
  private val Whole       = concat(ParseComplete, BindComplete, Description, row(text("ab"), NullCell), Done, ready())
  private val Empty       = Array.emptyByteArray

  private def int1(values: Int*): Array[Byte] = values.map(_.toByte).toArray

  "An answer whose sizes hold" should {

    "be handed over unchanged" in {
      passes(Whole)
    }

    "be handed over for the empty and fixed types" in {
      passes(concat(ParseComplete, BindComplete, CloseComplete, NoData, NoParameters, msg('s', Empty), msg('I', Empty), ready()))
      passes(concat(msg('t', concat(int2(2), int4(23), int4(25))), setting("TimeZone", "UTC"), error("no"), ready('E')))
    }

    "pass a type Helio does not know by its stated size" in {
      passes(concat(msg('q', int1(1, 2, 3)), msg('d', Empty), ready()))
    }

    "leave notices and notifications out, of any size, in place" in {
      val long = notice("x" * 5000)
      val a    = msg('A', concat(int4(1), cstr("channel"), cstr("payload")))
      passes(concat(long, ParseComplete, a, BindComplete, long, ready(), long), expected = Some(concat(ParseComplete, BindComplete, ready())))
    }

    "pass the login requests" in {
      val requests = Seq(int4(0), int4(3), concat(int4(5), int1(1, 2, 3, 4)), concat(int4(10), cstr("SCRAM-SHA-256"), cstr("SCRAM-SHA-256-PLUS"), int1(0)),
        concat(int4(11), "r=abc".getBytes), concat(int4(12), "v=abc".getBytes), int4(7), int4(9), concat(int4(99), int1(1, 2)))
      requests.foreach(body => passes(msg('R', body)))
      passes(concat(msg('v', concat(int4(196608), int4(1), cstr("_pq_.x"))), msg('K', concat(int4(1), int4(2)))))
    }
  }

  "A message's stated size" should {

    "cover at least itself" in {
      Seq('T', 'D', 'C', 'Z', 'E', 'N', 'A', 'S', 'q').foreach { kind =>
        refused(concat(stated(kind, 3, Empty), ready()), "a size below its own")
        refused(concat(stated(kind, -1, Empty), ready()), "a size below its own")
      }
    }

    "be within the limit of a read for a read's answers, and the smaller one elsewhere" in {
      val over = msg('C', cstr("S" * 1500))
      passes(concat(over, ready()))
      refused(concat(over, ready()), "a message over its limit", request = SimpleRequest)
      refused(concat(over, ready()), "a message over its limit", reading = false)
      refused(concat(msg('C', cstr("S" * 2000)), ready()), "a message over its limit")
    }

    "be at most the negotiation limit for a protocol negotiation" in {
      refused(msg('v', concat(int4(196608), int4(1), cstr("o" * 60))), "a message over its limit")
    }

    "be exactly what an empty type, a ready-for-query, a command result and a key have" in {
      Seq('1', '2', '3', 'n', 's', 'I').foreach(kind => refused(msg(kind, int1(0)), "a size its type does not have"))
      refused(msg('Z', int1('I', 0)), "a size its type does not have")
      refused(msg('Z', Empty), "a size its type does not have")
      refused(msg('C', Empty), "a size its type does not have")
      refused(msg('K', int1(0, 0, 1)), "a size its type does not have")
    }
  }

  "A message the driver reads by content" should {

    val Early = "content that ends before its stated size"
    val Late  = "content that ends after its stated size"

    // The content followed by one more byte inside the stated size, and the same content cut short by one.
    def both(kind: Char, body: Array[Byte]): Unit = {
      refused(concat(msg(kind, concat(body, int1(7))), ready()), Early)
      refused(concat(msg(kind, body.dropRight(1)), ready()), Late)
      ()
    }

    "end exactly at its stated size (row description)" in {
      both('T', concat(int2(2), column("v"), column("w")))
      refused(msg('T', int2(0) ++ int1(1)), Early)
      refused(msg('T', Empty), Late)
    }

    "end exactly at its stated size (parameter description, setting)" in {
      both('t', concat(int2(2), int4(23), int4(25)))
      both('t', int2(0))
      both('S', concat(cstr("name"), cstr("value")))
    }

    "end exactly at its stated size (login, negotiation)" in {
      both('R', int4(0))
      both('R', concat(int4(5), int1(1, 2, 3, 4)))
      both('R', concat(int4(10), cstr("SCRAM-SHA-256"), int1(0)))
      both('v', concat(int4(196608), int4(1), cstr("o")))
      both('v', concat(int4(196608), int4(0)))
    }
  }

  "A row" should {
    def bad(body: Array[Byte], reason: String) = refused(concat(msg('D', body), Done, ready()), reason)

    "add up to its message" in {
      bad(Empty, "a row with no column count")
      bad(concat(int2(2), int4(0)), "a row that does not add up")
      bad(concat(int2(1), text("a"), int1(0)), "a row that does not add up")
      bad(concat(int2(0), int1(0)), "a row that does not add up")
    }

    "hold cells that are null, empty or fit" in {
      passes(concat(Description, row(text(""), NullCell), Done, ready()))
      bad(concat(int2(1), int4(-2)), "a cell that does not fit its row")
      bad(concat(int2(1), int4(5), int1(1, 2)), "a cell that does not fit its row")
      bad(concat(int2(2), int4(2), int1(1, 2), int4(1), int1(3)).dropRight(2), "a cell that does not fit its row")
      bad(concat(int2(2), int4(3), int1(1, 2, 3), int1(0, 0)), "a cell that does not fit its row")
    }
  }

  "A column" should {

    "be binary only for a built-in type that is not an array" in {
      passes(concat(rowDescription(column("n", oid = Int4Oid, format = 1)), ready()))
      val reason = "a binary column of a type read as text"
      refused(concat(rowDescription(column("a", oid = 1007, format = 1)), ready()), reason)
      refused(concat(rowDescription(column("u", oid = 99999, format = 1)), ready()), reason, reading = false)
    }

    "hold a number cell of a read's own statement to a number's length" in {
      def rows(value: String) = concat(Description, row(text("a" * 100), text(value)), Done, ready())
      passes(rows("1" * 20))
      refused(rows("1" * 21), "a cell longer than its type allows")
      passes(rows("1" * 21), reading = false)
    }
  }

  "The first byte on a plain connection" should {

    "be handed over alone, and a reply to the TLS request not walked" in {
      Seq('S', 'N').foreach { reply =>
        val stream = new PgAnswerStream(new Parts(Seq(concat(int1(reply), Login))), limits, plain = true)
        val bytes  = new Array[Byte](100)
        stream.read(bytes, 0, 100) shouldBe 1
        bytes(0) shouldBe reply.toByte
        drain(stream) shouldBe Login
      }
    }

    "be walked as a message type otherwise" in {
      val stream = new PgAnswerStream(new Parts(Seq(Login)), limits, plain = true)
      stream.read(new Array[Byte](100), 0, 100) shouldBe 1
      drain(stream) shouldBe Login.drop(1)
    }
  }

  "The stream" should {

    "check what is skipped like what is read" in {
      val (stream, out) = loggedIn(Seq(concat(notice("n"), CloseComplete, ready(), row(text("a" * 5000)), ready())))
      out.write(SimpleRequest)
      var skipped = 0L
      while (skipped < CloseComplete.length + ready().length) skipped += stream.skip(CloseComplete.length + ready().length - skipped)
      out.write(SimpleRequest)
      intercept[IOException](while (stream.skip(4096) > 0) ()).getMessage should include("a batch over")
    }

    "report the end of the stream, also after dropped messages, and never read zero bytes" in {
      val (stream, _) = loggedIn(Seq(notice("last")))
      stream.read(new Array[Byte](100), 0, 100) shouldBe -1
      stream.read() shouldBe -1
    }

    "say how much of the socket is waiting" in {
      val stream = new PgAnswerStream(new Parts(Seq(Login)), limits, plain = false)
      stream.available() shouldBe Login.length
    }

    "pass a timeout through and carry on" in {
      val parts = new Parts(Seq(Login))
      var fail  = true
      val slow = new InputStream {
        override def read(): Int = parts.read()
        override def read(b: Array[Byte], o: Int, l: Int): Int =
          if (fail) { fail = false; throw new SocketTimeoutException("later") }
          else parts.read(b, o, l)
      }
      val stream = new PgAnswerStream(slow, limits, plain = false)
      intercept[SocketTimeoutException](stream.read(new Array[Byte](10), 0, 10))
      drain(stream) shouldBe Login
    }

    "fail every later read after a refusal" in {
      val (stream, out) = loggedIn(Seq(stated('C', 3, Empty), ready()))
      out.write(SimpleRequest)
      val first  = intercept[IOException](drain(stream))
      val second = intercept[IOException](stream.read())
      second.getMessage shouldBe first.getMessage
      second should not be theSameInstanceAs(first)
    }

    "send every byte of a request on, and know requests split anywhere" in {
      val request = concat(StatementRequest, SimpleRequest)
      (1 until request.length).foreach { k =>
        val sent          = new ByteArrayOutputStream()
        val stream        = new PgAnswerStream(new Parts(Seq(Login, ready(), ready())), limits, plain = false)
        val out           = stream.watching(sent)
        drain(stream, Login.length)
        out.write(request, 0, k)
        out.write(request, k, request.length - k)
        drain(stream) shouldBe concat(ready(), ready())
        sent.toByteArray shouldBe request
      }
    }
  }
}
