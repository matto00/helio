package com.helio.domain.connectors

import org.scalatest.concurrent.ScalaFutures
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.duration.DurationInt
import scala.concurrent.{ExecutionContext, Future, Promise}

/** HEL-1012 D5: the per-instance large-read permit pool. */
class LargeReadGateSpec extends AnyWordSpec with Matchers with ScalaFutures {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(5, Seconds), Span(20, Millis))
  private val Default = 8L * 1024L * 1024L
  private val Big     = 10L * 1024L * 1024L

  "LargeReadGate.withPermit" should {
    "run a read at or below the system default without a permit, even with every permit held" in {
      val gate = new LargeReadGate(permits = 1, acquireTimeout = 100.millis)
      val held = Promise[Either[String, Int]]()
      gate.withPermit(Big, Default)(held.future)
      gate.withPermit(Default, Default)(Future.successful(Right(7))).futureValue shouldBe Right(7)
      held.success(Right(0))
    }

    "fail a large read with the busy error after the wait while the only permit is held" in {
      val gate = new LargeReadGate(permits = 1, acquireTimeout = 100.millis)
      val held = Promise[Either[String, Int]]()
      gate.withPermit(Big, Default)(held.future)
      gate.withPermit(Big, Default)(Future.successful(Right(1))).futureValue shouldBe Left("Server busy with other large source reads; try again shortly")
      held.success(Right(0))
    }

    "release exactly once on success, failure and a thrown read" in {
      val gate = new LargeReadGate(permits = 1, acquireTimeout = 100.millis)
      gate.withPermit(Big, Default)(Future.successful(Right(1))).futureValue shouldBe Right(1)
      gate.withPermit(Big, Default)(Future.failed[Either[String, Int]](new RuntimeException("x"))).failed.futureValue.getMessage shouldBe "x"
      gate.withPermit(Big, Default)(throw new RuntimeException("sync")).failed.futureValue.getMessage shouldBe "sync"
      gate.withPermit(Big, Default)(Future.successful(Right(2))).futureValue shouldBe Right(2)
    }

    "hand a freed permit to a waiting read" in {
      val gate = new LargeReadGate(permits = 1, acquireTimeout = 5.seconds)
      val held = Promise[Either[String, Int]]()
      gate.withPermit(Big, Default)(held.future)
      val waiting = gate.withPermit(Big, Default)(Future.successful(Right(3)))
      waiting.isCompleted shouldBe false
      held.success(Right(0))
      waiting.futureValue shouldBe Right(3)
    }
  }
}
