package com.helio.api.routes.sources

import com.helio.services.sources.WebhookRefusal
import com.helio.services.sources.signing.{FlatBuffer, UnverifiedBodyPool}
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity}
import org.apache.pekko.stream.scaladsl.{Keep, Source}
import org.apache.pekko.stream.OverflowStrategy
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.lang.ref.WeakReference
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2271 task 2.6: a body is held in one flat array whatever pieces it arrives in, and what it holds is what was reserved. */
class WebhookBodyReaderSpec extends AnyWordSpec with Matchers with HelioRouteTest {

  private val Timeout = WebhookRefusal(408, "timed out")
  private val Kib     = 1024
  private val Mib     = 1024 * 1024

  /** What a buffer reserved and gave back, with the peak. */
  private final class Ledger(limit: Long = Long.MaxValue) {
    var held, peak = 0L
    def reserve(n: Long): Boolean = if (held + n > limit) false else { held += n; peak = peak max held; true }
    def unreserve(n: Long): Unit  = held -= n
  }

  private def growing(ledger: Ledger): FlatBuffer = {
    ledger.reserve(UnverifiedBodyPool.InitialBytes.toLong)
    new FlatBuffer(UnverifiedBodyPool.InitialBytes, 2 * Mib, ledger.reserve, ledger.unreserve)
  }

  private def entity(chunks: Source[ByteString, Any]) = HttpEntity(ContentTypes.`application/json`, chunks)

  private def read(chunks: Source[ByteString, Any], buffer: FlatBuffer, deadline: FiniteDuration = 10.seconds) =
    Await.result(WebhookBodyReader.read(entity(chunks), buffer, deadline, Timeout)(system.dispatcher, materializer), 30.seconds)

  private def inChunks(bytes: Array[Byte], size: Int): Source[ByteString, Any] =
    Source.fromIterator(() => bytes.grouped(size).map(ByteString(_)))

  private def body(n: Int): Array[Byte] = Array.tabulate(n)(i => ('a' + i % 26).toByte)

  "a growing buffer" should {
    "hold the same bytes for every chunk size, reserving the heap its arrays take, no more than 5 MiB at its peak" in {
      for ((length, size) <- Vector(100 -> 1, 200 * Kib -> 1, 2 * Mib -> 8, 2 * Mib -> 2 * Mib, 2 * Mib - 1 -> 4096)) withClue(s"$length/$size") {
        val ledger = new Ledger
        val buffer = growing(ledger)
        read(inChunks(body(length), size), buffer) shouldBe Right(ByteString(body(length)))
        ledger.peak should be <= (5L * Mib)
        ledger.held shouldBe FlatBuffer.heapBytes(buffer.capacity)
        buffer.capacity should be <= (2 * Mib)
      }
    }

    "charge a large array the whole regions it occupies" in {
      Vector(64 * Kib, 512 * Kib - 1, 512 * Kib, Mib, 2 * Mib).map(FlatBuffer.heapBytes) shouldBe
        Vector(64L * Kib, 512L * Kib - 1, 1L * Mib, 2L * Mib, 3L * Mib)
    }

    "copy a body much shorter than its array to one of its own size" in {
      val ledger = new Ledger
      val buffer = growing(ledger)
      read(Source.single(ByteString("[1]")), buffer) shouldBe Right(ByteString("[1]"))
      buffer.capacity shouldBe 3
      ledger.held shouldBe 3L
      // An array sized for a body that was never declared or sent: the token path's case.
      val exact = new FlatBuffer(2 * Mib, 2 * Mib, _ => true, _ => ())
      read(Source.single(ByteString("[1]")), exact) shouldBe Right(ByteString("[1]"))
      exact.capacity shouldBe 3
    }

    "keep a small body's least reservation while copying it to an array of its own size" in {
      val ledger = new Ledger
      ledger.reserve(UnverifiedBodyPool.InitialBytes.toLong)
      val buffer = new FlatBuffer(UnverifiedBodyPool.InitialBytes, 2 * Mib, ledger.reserve, ledger.unreserve,
        floor = UnverifiedBodyPool.InitialBytes.toLong)
      read(inChunks(body(20 * Kib), 1000), buffer) shouldBe Right(ByteString(body(20 * Kib)))
      buffer.capacity shouldBe 20 * Kib
      ledger.held shouldBe UnverifiedBodyPool.InitialBytes.toLong
    }

    "answer the busy 503 when it cannot grow" in {
      val ledger = new Ledger(limit = 100L * Kib)
      read(inChunks(body(200 * Kib), 1024), growing(ledger)) shouldBe Left(WebhookRefusal.Busy)
    }

    "refuse a body past its limit, and one not finished in time" in {
      read(inChunks(body(2 * Mib + 1), 64 * Kib), growing(new Ledger)) shouldBe Left(WebhookRefusal.TooLarge)
      read(Source.single(ByteString("[")).concat(Source.maybe[ByteString]), growing(new Ledger), 300.millis) shouldBe Left(Timeout)
    }
  }

  "a body sent in one-byte chunks" should {
    "not keep the chunks while it is being read" in {
      val count          = 2000
      val (queue, chunks) = Source.queue[ByteString](count, OverflowStrategy.backpressure).preMaterialize()(materializer)
      val result         = WebhookBodyReader.read(entity(chunks), growing(new Ledger), 30.seconds, Timeout)(system.dispatcher, materializer)
      // The ARRAYS are watched: `++` wraps a chunk's array in a new object, so the chunk object itself can go while its bytes are kept.
      val references     = (1 to count).map { _ =>
        val bytes = Array[Byte]('a')
        queue.offer(ByteString.fromArrayUnsafe(bytes))
        new WeakReference(bytes)
      }
      def alive = references.count(_.get != null)
      var tries = 0
      while (tries < 50 && alive > 100) { System.gc(); Thread.sleep(100); tries += 1 }
      val kept = alive
      queue.complete()
      Await.result(result, 30.seconds).map(_.length) shouldBe Right(count)
      kept should be <= 100
    }
  }
}
