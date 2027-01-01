package com.helio.domain.connectors

import org.scalatest.Assertion
import org.scalatest.matchers.should.Matchers

import java.io.{ByteArrayOutputStream, IOException, InputStream, OutputStream}

import PgWire._

/** HEL-2346: drives a [[PgAnswerStream]] with small limits, delivering each answer whole, split in two at every byte, and byte by byte. */
trait PgAnswerStreamSupport { self: Matchers =>

  protected val limits: PgAnswerLimits = PgAnswerLimits(
    read = PgAnswerTotals(messageBytes = 2000, batchBytes = 4000, rowCostBytes = 5000, keptBytes = 100000),
    other = PgAnswerTotals(messageBytes = 1000, batchBytes = 1000, rowCostBytes = 2000, keptBytes = 60000),
    settingsBytes = 3000,
    negotiationBytes = 64
  )

  /** Gives back at most the current part, as a socket that received the bytes in these parts would. */
  protected final class Parts(parts: Seq[Array[Byte]]) extends InputStream {
    private var queue = parts.filter(_.nonEmpty).toList
    private var at    = 0
    override def read(): Int = throw new UnsupportedOperationException
    override def read(bytes: Array[Byte], offset: Int, length: Int): Int = queue match {
      case Nil => -1
      case head :: rest =>
        val count = math.min(length, head.length - at)
        System.arraycopy(head, at, bytes, offset, count)
        at += count
        if (at == head.length) { queue = rest; at = 0 }
        count
    }
    override def available(): Int = queue.headOption.fold(0)(_.length - at)
  }

  protected val Login: Array[Byte] = concat(AuthenticationOk, ready())

  /** Requests as the driver sends them. */
  protected val SimpleRequest: Array[Byte]    = msg('Q', cstr("BEGIN"))
  protected val StatementRequest: Array[Byte] =
    concat(msg('P', cstr("")), msg('B', cstr("")), msg('D', cstr("P")), msg('E', cstr("")), msg('S', Array.emptyByteArray))
  protected val FetchRequest: Array[Byte]     = concat(msg('E', cstr("")), msg('S', Array.emptyByteArray))

  protected def drain(stream: InputStream, most: Int = Int.MaxValue, buffer: Int = 8192): Array[Byte] = {
    val out   = new ByteArrayOutputStream()
    val bytes = new Array[Byte](buffer)
    var got   = 0
    while (got >= 0 && out.size < most) {
      got = stream.read(bytes, 0, math.min(buffer, most - out.size))
      if (got > 0) out.write(bytes, 0, got)
    }
    out.toByteArray
  }

  /** A stream past its login, with `parts` still to come, and the output its requests are written to. */
  protected def loggedIn(parts: Seq[Array[Byte]]): (PgAnswerStream, OutputStream) = {
    val stream = new PgAnswerStream(new Parts(Login +: parts), limits, plain = false)
    val out    = stream.watching(new ByteArrayOutputStream())
    drain(stream, Login.length) shouldBe Login
    (stream, out)
  }

  /** The bytes handed over for `answer` to `request`, as part of a statement of a read or not. */
  protected def answer(bytes: Seq[Array[Byte]], request: Array[Byte], reading: Boolean): Either[String, Seq[Byte]] = {
    val (stream, out) = loggedIn(bytes)
    def run() = {
      out.write(request)
      drain(stream).toSeq
    }
    try Right(if (reading) stream.statement(run()) else run())
    catch { case e: IOException => Left(e.getMessage) }
  }

  protected def deliveries(bytes: Array[Byte]): Seq[Seq[Array[Byte]]] =
    Seq(Seq(bytes), bytes.map(b => Array(b)).toSeq) ++ (1 until bytes.length).map(k => Seq(bytes.take(k), bytes.drop(k)))

  /** Handed over as `expected`, however it arrives. */
  protected def passes(bytes: Array[Byte], expected: Option[Array[Byte]] = None, request: Array[Byte] = StatementRequest,
      reading: Boolean = true): Assertion = {
    deliveries(bytes).foreach(parts => answer(parts, request, reading) shouldBe Right(expected.getOrElse(bytes).toSeq))
    succeed
  }

  /** Refused for `reason`, however it arrives. */
  protected def refused(bytes: Array[Byte], reason: String, request: Array[Byte] = StatementRequest, reading: Boolean = true): Assertion = {
    deliveries(bytes).foreach { parts =>
      answer(parts, request, reading).left.map(_.stripPrefix("PostgreSQL answer refused: ")) shouldBe Left(reason)
    }
    succeed
  }
}
