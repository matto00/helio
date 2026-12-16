package com.helio.services.ratelimit

import com.helio.testsupport.{CapturingLog, MutableClock}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Duration

/** HEL-837 D5: a wrong trusted-hop count is visible in a running service, from counts alone. */
class ProxyTopologyMonitorSpec extends AnyWordSpec with Matchers {

  private val Secret = "203.0.113.77"
  private val Ok     = IpResolution.Resolved(IpKey(s"4:$Secret", None))
  private def tooShort = IpResolution.Unresolved("too_short", fault = true)
  private def unusable = IpResolution.Unresolved("non_public", fault = true)

  private final class Fixture(hops: Int, limited: () => Long = () => 0L) {
    val clock   = new MutableClock
    val log     = new CapturingLog
    val monitor = new ProxyTopologyMonitor(hops, clock, log, limited)
    def tenMinutes(): Unit = clock.advance(Duration.ofMinutes(10))
    def feed(n: Int, length: Int, r: IpResolution = Ok): Unit = (1 to n).foreach(_ => monitor.observe(length, r))
  }

  "a chain shorter than configured" should {
    "log an error at once naming the counts, at most once per ten minutes" in {
      val f = new Fixture(hops = 2)
      f.monitor.observe(1, tooShort)
      f.log.at("ERROR") should have size 1
      f.log.at("ERROR").head should (include("configured=2") and include("shortest=1"))
      f.feed(5, 1, tooShort)
      f.log.at("ERROR") should have size 1
      f.tenMinutes()
      f.monitor.observe(0, tooShort)
      f.log.at("ERROR") should have size 2
    }
    "count a missing header as length 0" in {
      val f = new Fixture(hops = 1)
      f.monitor.observe(0, tooShort)
      f.log.at("ERROR").head should include("shortest=0")
    }
  }

  "a chain longer than configured" should {
    "warn at once on the first such request of an instance that has not seen a match" in {
      val f = new Fixture(hops = 1)
      f.monitor.observe(3, Ok)
      f.log.at("WARN") should have size 1
      f.log.at("ERROR") shouldBe empty
      f.feed(4, 3)
      f.log.at("WARN") should have size 1
    }
    "not warn at once once the instance has seen a chain of exactly N" in {
      val f = new Fixture(hops = 1)
      f.monitor.observe(1, Ok)
      f.monitor.observe(3, Ok)
      f.log.at("WARN") shouldBe empty
    }
    "log an error naming the counts when at least half of a window is longer (a proxy was added)" in {
      val f = new Fixture(hops = 1)
      f.feed(20, 3)
      f.log.at("ERROR") shouldBe empty // a window closes only on the next request
      f.tenMinutes()
      f.monitor.observe(3, Ok)
      val errors = f.log.at("ERROR")
      errors should have size 1
      errors.head should (include("configured=1") and include("longest=3") and include("longer=20") and include("requests=20"))
      f.log.at("WARN") should have size 1
    }
    "also log it at exactly half" in {
      val f = new Fixture(hops = 1)
      f.feed(10, 1)
      f.feed(10, 2)
      f.tenMinutes()
      f.monitor.observe(1, Ok)
      f.log.at("ERROR") should have size 1
    }
  }

  "a few padded requests" should {
    "log no error and confirm the window" in {
      val f = new Fixture(hops = 1)
      f.feed(11, 1)
      f.feed(9, 2)
      f.tenMinutes()
      f.monitor.observe(1, Ok)
      f.log.at("ERROR") shouldBe empty
      f.log.at("INFO").count(_.contains("Client address topology confirmed")) shouldBe 2 // first request + window close
    }
  }

  "the window" should {
    "not close before 20 requests, however long it has been" in {
      val f = new Fixture(hops = 1)
      f.feed(5, 3)
      f.tenMinutes(); f.tenMinutes()
      f.monitor.observe(3, Ok)
      f.log.at("ERROR") shouldBe empty
    }
    "not close before ten minutes, however many requests" in {
      val f = new Fixture(hops = 1)
      f.feed(100, 3)
      f.log.at("ERROR") shouldBe empty
    }
    "report the addresses refused in the window as a count, never the addresses" in {
      val f = new Fixture(hops = 1, limited = () => 3L)
      f.feed(20, 1)
      f.tenMinutes()
      f.monitor.observe(1, Ok)
      f.log.at("INFO").exists(_.contains("limited=3")) shouldBe true
    }
  }

  "confirmation" should {
    "be logged once on the first request of exactly N entries" in {
      val f = new Fixture(hops = 2)
      f.monitor.observe(2, Ok)
      f.feed(5, 2)
      f.log.at("INFO").count(_.contains("Client address topology confirmed")) shouldBe 1
    }
    "also be logged at each clean window close" in {
      val f = new Fixture(hops = 1)
      f.feed(20, 1)
      f.tenMinutes()
      f.monitor.observe(1, Ok)
      f.log.at("INFO").count(_.contains("Client address topology confirmed")) shouldBe 2
    }
    "not be logged for a window that held a shorter chain, an unusable entry, or half longer" in {
      val shorter = new Fixture(hops = 2)
      shorter.feed(19, 2); shorter.monitor.observe(1, tooShort)
      shorter.tenMinutes(); shorter.monitor.observe(2, Ok)
      shorter.log.at("INFO").count(_.contains("confirmed")) shouldBe 1 // only the first request

      val bad = new Fixture(hops = 1)
      bad.feed(19, 1); bad.monitor.observe(1, unusable)
      bad.tenMinutes(); bad.monitor.observe(1, Ok)
      bad.log.at("INFO").count(_.contains("confirmed")) shouldBe 1
    }
    "never cancel an error" in {
      val f = new Fixture(hops = 2)
      f.monitor.observe(1, tooShort)
      f.feed(3, 2)
      f.log.at("ERROR") should have size 1
    }
  }

  "an unusable trusted entry" should {
    "log an error, throttled, and never count as a match" in {
      val f = new Fixture(hops = 1)
      f.monitor.observe(1, unusable)
      f.log.at("ERROR") should have size 1
      f.log.at("INFO") shouldBe empty
      f.feed(5, 1, unusable)
      f.log.at("ERROR") should have size 1
      f.tenMinutes()
      f.monitor.observe(1, unusable)
      f.log.at("ERROR") should have size 2
    }
  }

  "no log line" should {
    "carry an address, whatever mix of requests arrived" in {
      val f = new Fixture(hops = 1, limited = () => 2L)
      f.monitor.observe(3, Ok); f.monitor.observe(0, tooShort); f.monitor.observe(1, unusable)
      f.feed(30, 3)
      f.tenMinutes()
      f.monitor.observe(1, Ok)
      f.log.lines should not be empty
      f.log.lines.foreach(_.text should not include Secret)
      f.log.lines.foreach(_.text should not include "203.0.113")
    }
  }
}
