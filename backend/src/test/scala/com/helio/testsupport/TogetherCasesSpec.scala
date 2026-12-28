package com.helio.testsupport

import org.scalatest.events.{Event, TestFailed, TestStarting, TestSucceeded}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.{Args, Reporter}

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{ConcurrentLinkedQueue, CountDownLatch, CyclicBarrier, TimeUnit}
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

/** [[TogetherCases]], by running a suite that uses it and reading which of its tests passed and which failed. */
class TogetherCasesSpec extends AnyWordSpec with Matchers {

  /** (passed, failed with its message), by test name. */
  private def run(suite: AnyWordSpec): (Set[String], Map[String, String]) = {
    val events = new ConcurrentLinkedQueue[Event]()
    val reporter: Reporter = e => { events.add(e); () }
    suite.run(None, Args(reporter))
    val seen = events.asScala.toList
    seen.collect { case e: TestStarting => e } should not be empty
    seen.collect { case e: TestSucceeded => e.testName }.toSet ->
      seen.collect { case e: TestFailed => e.testName -> e.message }.toMap
  }

  private class Mixed extends AnyWordSpec with TogetherCasesSupport {
    private val group = new TogetherCases(limit = 2.seconds, atOnce = 2)
    "cases" should {
      "pass".startedWith(group) { () }
      "fail".startedWith(group) { throw new AssertionError("its own failure") }
      "never end".startedWith(group) { new CountDownLatch(1).await() }
      "pass after the others".startedWith(group) { () }
    }
  }

  private class Overlapping extends AnyWordSpec with TogetherCasesSupport {
    val running = new AtomicInteger(0)
    val most    = new AtomicInteger(0)
    private val group = new TogetherCases(limit = 3.seconds, atOnce = 3)
    private val meet  = new CyclicBarrier(3)

    private def counted(): Unit = {
      most.accumulateAndGet(running.incrementAndGet(), math.max)
      // Passes only when three cases are running at the same time.
      meet.await(2, TimeUnit.SECONDS)
      running.decrementAndGet()
      ()
    }

    "cases" should {
      (1 to 6).foreach(i => s"meet two others, $i".startedWith(group)(counted()))
    }
  }

  private class Queued extends AnyWordSpec with TogetherCasesSupport {
    private val group = new TogetherCases(limit = 1.second, atOnce = 1)
    "cases" should {
      (1 to 3).foreach(i => s"take most of the limit, $i".startedWith(group)(Thread.sleep(600)))
    }
  }

  "a group of cases" should {
    "turn exactly its own test red for a failing case and for one that never ends" in {
      val (passed, failed) = run(new Mixed)
      passed shouldBe Set("cases should pass", "cases should pass after the others")
      failed.keySet shouldBe Set("cases should fail", "cases should never end")
      failed("cases should fail") should include("its own failure")
      failed("cases should never end") should include("had not ended")
    }

    "run its cases at the same time, never more than the number asked for" in {
      val suite            = new Overlapping
      val (passed, failed) = run(suite)
      failed shouldBe empty
      passed should have size 6
      suite.most.get shouldBe 3
    }

    "time a queued case from its own start, not from the group's" in {
      val (passed, failed) = run(new Queued)
      failed shouldBe empty
      passed should have size 3
    }
  }
}
