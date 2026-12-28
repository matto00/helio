package com.helio.testsupport

import org.scalactic.source.Position
import org.scalatest.Assertions.fail
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.{CountDownLatch, Semaphore, TimeUnit}
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.FiniteDuration

/** Test cases that spend their time waiting for a deadline of their own, started together so that the waits overlap. The first test of a
 *  group to run starts every case of it on daemon threads, at most `atOnce` at a time; each test then waits for its own case and rethrows
 *  that case's failure. A case that has not ended `limit` after its own start fails its own test and gives its slot to the next one, so it
 *  cannot hold up the others. Cases must not share mutable state. */
final class TogetherCases(limit: FiniteDuration, atOnce: Int = 6) {

  private val cases    = ArrayBuffer.empty[Case]
  private val launched = new AtomicBoolean(false)

  /** Registers a case, while the spec is being constructed. The returned case must be awaited by exactly the test that owns it. */
  def add(body: () => Any): Case = {
    require(!launched.get, "a case cannot be added to a group that has started")
    val added = new Case(body)
    cases += added
    added
  }

  private def launch(): Unit =
    if (launched.compareAndSet(false, true)) {
      val slots = new Semaphore(atOnce)
      daemon("together-dispatch") {
        cases.foreach { c =>
          slots.acquire()
          c.start()
          daemon("together-watch") { c.waitForEnd(); slots.release() }
        }
      }
      ()
    }

  private def daemon(name: String)(body: => Unit): Thread = {
    val t = new Thread(() => body, name)
    t.setDaemon(true)
    t.start()
    t
  }

  final class Case private[TogetherCases] (body: () => Any) {
    private val started                     = new CountDownLatch(1)
    private val ended                       = new CountDownLatch(1)
    @volatile private var startedAt         = 0L
    @volatile private var endedAt           = 0L
    @volatile private var failure           = Option.empty[Throwable]
    @volatile private var thread: Thread    = null

    private[TogetherCases] def start(): Unit = {
      startedAt = System.nanoTime()
      thread = daemon("together-case") {
        try { body(); () }
        catch { case e: Throwable => failure = Some(e) }
        finally { endedAt = System.nanoTime(); ended.countDown() }
      }
      started.countDown()
    }

    /** True once the case has ended, waiting until `limit` after its start at most. */
    private[TogetherCases] def waitForEnd(): Boolean =
      ended.await(math.max(0L, startedAt + limit.toNanos - System.nanoTime()), TimeUnit.NANOSECONDS)

    def await()(implicit pos: Position): Unit = {
      launch()
      // Every earlier case frees its slot within `limit`, so this wait ends.
      started.await()
      if (!waitForEnd() || endedAt - startedAt > limit.toNanos) {
        thread.interrupt()
        fail(s"the case had not ended $limit after its own start")
      }
      failure.foreach(e => throw e)
    }
  }
}

/** The `"name".startedWith(group) { ... }` form of a WordSpec test whose body is a case of a [[TogetherCases]] group. */
trait TogetherCasesSupport { self: AnyWordSpec =>

  implicit final class TogetherTestName(name: String) {
    def startedWith(group: TogetherCases)(body: => Any)(implicit pos: Position): Unit = {
      val own = group.add(() => body)
      name in own.await()
    }
  }
}
