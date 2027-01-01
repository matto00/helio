package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.{ByteArrayOutputStream, IOException, OutputStream}
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}

import PgWire._

/** HEL-2346: what the driver holds above a read's reserve is charged to the read's rows account, and given back when it is dropped. The
 *  stream is driven directly, so every figure is exact. */
class PgAnswerAccountSpec extends AnyWordSpec with Matchers with PgAnswerStreamSupport {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private val Reserve = 52000L
  private val Buffer  = 8192L
  private val Number  = 1000L
  private val Empty   = Array.emptyByteArray
  private val Done    = command("SELECT 1")
  private val Wide    = PgAnswerTotals(messageBytes = 100000, batchBytes = 100000, rowCostBytes = 100000, keptBytes = 1000000)
  private val held    = PgAnswerLimits(read = Wide, other = Wide, numberBytes = Number, leastBufferBytes = Buffer)

  private val Description = rowDescription(column("v"))
  private val Batch       = concat(Array.fill(8)(row(text("a" * 2500))): _*)
  private val PerBatch    = 8 * (2500L + PgAnswerLimits.rowCost(1))
  private val RowText     = 5 * 2500L // the largest row of a batch, as text: its cell's string, and the copies made to turn it
  // The first answer, then two fetches: each of one batch, the last one complete.
  private val First       = concat(ParseComplete, BindComplete, Description, Batch, msg('s', Empty), ready('T'))
  private val Again       = concat(Batch, msg('s', Empty), ready('T'))
  private val Last        = concat(Batch, Done, ready('T'))

  private final class Read(parts: Seq[Array[Byte]], capacity: Long = 1000000, claim: Long = Reserve, limit: PgAnswerLimits = held) {
    val pool    = new WeightedReadPool(capacity)
    val unit    = new RowsHold(pool, ClaimBudget.perClaim(100.millis))
    val account = Await.result(unit.claimAndOpen(claim), 5.seconds).get
    val stream  = new PgAnswerStream(new Parts(Login +: parts), limit, plain = false)
    val out: OutputStream = stream.watching(new ByteArrayOutputStream())
    drain(stream, Login.length)

    def charged[T](ceiling: Long = capacity, reserve: Long = Reserve)(body: => T): T = stream.charged(account, reserve, ceiling)(body)
    def request(bytes: Array[Byte]): Unit                   = out.write(bytes)
    def take(count: Int): Unit                              = { drain(stream, count); () }
    /** What the pool has granted the unit beyond its claim. */
    def grown: Long = unit.heldBytes - claim
    def expected: Long = math.max(0L, stream.heldBytes - Reserve)
  }

  "A read with ordinary batches" should {
    "charge nothing beyond its claim" in {
      val read = new Read(Seq(concat(ParseComplete, BindComplete, Description, Batch, Done, ready('T'))))
      read.charged() {
        read.request(StatementRequest)
        read.take(Int.MaxValue)
        read.stream.heldBytes should be < Reserve
        read.grown shouldBe 0L
      }
      read.pool.inUse shouldBe Reserve
    }
  }

  "A batch the reader still works on while the next arrives" should {

    "be charged with it, exactly, and given back when the driver takes the next" in {
      val read = new Read(Seq(First, Again, Last))
      read.charged() {
        read.request(StatementRequest)
        read.take(First.length)
        val one = read.stream.heldBytes
        read.grown shouldBe 0L

        read.request(FetchRequest)
        // Up to the ready-for-query, which is kept back: both batches are held.
        val bytes = new Array[Byte](Again.length)
        val got   = read.stream.read(bytes, 0, bytes.length)
        got shouldBe Again.length - ready().length
        // The bytes kept back, and the part of the socket that follows.
        read.stream.available() shouldBe ready().length + Last.length
        val both = read.stream.heldBytes
        read.grown shouldBe both - Reserve
        read.grown should be > 0L
        // Both batches, and no row's text yet.
        both should be > 2 * PerBatch + Buffer + Number
        both should be < 2 * PerBatch + Buffer + Number + 10000
        one should be > PerBatch + RowText

        // The driver asks for more: it has the new rows in place of the old, and turns them into text next.
        read.stream.read(bytes, 0, bytes.length) shouldBe ready().length
        val taken = read.stream.heldBytes
        taken shouldBe both - PerBatch + RowText + PgAnswerLimits.KeptOtherBytes // and the ready-for-query itself
        read.grown shouldBe read.expected

        // The text of the last row is gone when more rows are asked for.
        read.request(FetchRequest)
        read.stream.heldBytes shouldBe taken - RowText
        read.grown shouldBe read.expected
        read.take(Last.length)
        read.grown shouldBe read.expected
      }
      read.grown shouldBe 0L
      read.pool.inUse shouldBe Reserve
    }

    "stay counted until the ready-for-query has passed whole" in {
      // The driver still holds a row of the earlier batch while it reads that message. Its first byte arrives alone here.
      val read = new Read(Seq(First, Again.dropRight(5), Again.takeRight(5)))
      read.charged() {
        read.request(StatementRequest)
        read.take(First.length)
        read.request(FetchRequest)
        val bytes = new Array[Byte](Again.length)
        read.stream.read(bytes, 0, bytes.length) shouldBe Again.length - ready().length
        val both = read.stream.heldBytes
        read.stream.read(bytes, 0, bytes.length) shouldBe 1
        read.stream.heldBytes shouldBe both
        read.grown shouldBe both - Reserve
        read.stream.read(bytes, 0, bytes.length) shouldBe 5
        read.stream.heldBytes shouldBe both - PerBatch + RowText + PgAnswerLimits.KeptOtherBytes
        read.grown shouldBe read.expected
      }
      read.grown shouldBe 0L
    }

    "not lose a byte however the held-back answer is split" in {
      (1 until Again.length).by(997).toSeq.appendedAll(Again.length - 8 until Again.length).foreach { cut =>
        val read = new Read(Seq(First, Again.take(cut), Again.drop(cut)))
        read.charged() {
          read.request(StatementRequest)
          read.take(First.length)
          read.request(FetchRequest)
          drain(read.stream, Again.length) shouldBe Again
        }
        read.grown shouldBe 0L
      }
    }
  }

  "A type lookup in the middle of a batch" should {
    "be counted beside the batch, and leave the row's text counted" in {
      val lookup = concat(ParseComplete, BindComplete, rowDescription(column("typname")), row(text("n" * 5000)), Done, ready('T'))
      val read   = new Read(Seq(First, lookup))
      read.charged() {
        read.request(StatementRequest)
        read.take(First.length)
        val before = read.stream.heldBytes
        read.request(StatementRequest)
        read.take(lookup.length)
        val after = read.stream.heldBytes
        (after - before) should be >= 10000L // its rows, as the answer arriving and as what the driver keeps of it
        read.grown shouldBe read.expected
        // What the lookup returned stays with the connection.
        read.stream.lastingBytes should be >= Buffer + 5000
        // The text of the first batch's row is still counted: it goes only when more rows are asked for.
        read.request(FetchRequest)
        read.stream.heldBytes shouldBe after - RowText
      }
      read.grown shouldBe 0L
    }
  }

  "A column of a type the driver does not know" should {
    "be counted with the connection, for a read's own statement" in {
      val unknown = rowDescription(column("a", oid = 99999), column("b", oid = 99998), column("c"))
      val read    = new Read(Seq(concat(ParseComplete, BindComplete, unknown, Done, ready('T'))))
      val before  = read.stream.lastingBytes
      read.charged() {
        read.request(StatementRequest)
        read.take(Int.MaxValue)
      }
      read.stream.lastingBytes - before shouldBe 2 * PgAnswerLimits.TypeIdBytes
    }
  }

  "The text of the row being built" should {
    "be counted only up to the ceiling" in {
      val read = new Read(Seq(First))
      read.charged(ceiling = 45000, reserve = 40000) {
        read.request(StatementRequest)
        read.take(First.length)
        read.stream.heldBytes shouldBe 45000L
        read.grown shouldBe 0L // the 5,000 above this reserve come from the account's own claim
      }
    }

    "never be counted below nothing" in {
      val read = new Read(Seq(First))
      read.charged(ceiling = 0) {
        read.request(StatementRequest)
        read.take(First.length)
        read.stream.heldBytes should (be > PerBatch + Buffer + Number and be < PerBatch + Buffer + Number + 6000)
      }
    }
  }

  "The read buffer" should {
    "be counted with the smaller one it replaces while a larger message arrives" in {
      val large = setting("application_name", "n" * 40000)
      val read  = new Read(Seq(large.take(100), large.drop(100)))
      read.charged() {
        read.request(SimpleRequest)
        read.take(100)
        val arriving = read.stream.heldBytes
        read.take(large.length - 100)
        arriving - read.stream.heldBytes should be > 0L
        read.grown shouldBe read.expected
      }
    }
  }

  "A read without room" should {

    "fail as busy before the bytes are handed over, with nothing left charged" in {
      val read  = new Read(Seq(First, Again), capacity = Reserve)
      var taken = 0
      val failure = intercept[SqlRowsBusyException] {
        read.charged() {
          read.request(StatementRequest)
          read.take(First.length)
          read.request(FetchRequest)
          taken = drain(read.stream, Again.length).length
        }
      }
      failure.curated shouldBe SourceReadLimits.SourceRowsBusyMessage
      taken shouldBe 0
      intercept[IOException](read.stream.read())
      read.grown shouldBe 0L
      read.account.settle()
      read.unit.close()
      read.pool.inUse shouldBe 0L
    }
  }
}
