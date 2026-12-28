package com.helio.services.sources.signing

import com.helio.domain.connectors.{PrincipalSlots, WeightedReadPool}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}

/** HEL-2271 task 5.2 (design D4a): a network slot and the bytes are given back separately, each once, and one owner's verified bodies
 *  are capped. */
class UnverifiedBodyPoolSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private val Mib     = 1024L * 1024
  private val Least   = UnverifiedBodyPool.InitialBytes.toLong
  private def newPool = new UnverifiedBodyPool(new WeightedReadPool(32 * Mib), new PrincipalSlots(4), maxWait = 100.millis)

  private def admit(pool: UnverifiedBodyPool, network: String = "net"): UnverifiedHold =
    Await.result(pool.admit(network), 2.seconds).getOrElse(fail("not admitted"))

  "releaseSlot" should {
    "give back the network slot, once, and keep the bytes" in {
      val pool          = newPool
      val (first, other) = (admit(pool), admit(pool))
      first.releaseSlot()
      first.releaseSlot()
      pool.slots.held("net") shouldBe 1
      pool.bytes.inUse shouldBe 2 * Least
      first.release()
      first.release()
      first.releaseSlot()
      // The other hold's slot and bytes are untouched.
      pool.slots.held("net") shouldBe 1
      pool.bytes.inUse shouldBe Least
      other.release()
      pool.slots.held("net") shouldBe 0
      pool.bytes.inUse shouldBe 0L
    }

    "be done by release when it was not asked for" in {
      val pool = newPool
      admit(pool).release()
      pool.slots.principalsTracked shouldBe 0
      pool.bytes.inUse shouldBe 0L
    }
  }

  "the per-owner cap" should {
    def held(pool: UnverifiedBodyPool, bytes: Long): UnverifiedHold = {
      val hold = admit(pool, UUID.randomUUID().toString)
      hold.reserve(bytes - Least) shouldBe true
      hold
    }

    "let one owner's verified bodies hold 8 MiB, and no more, while another owner is unaffected" in {
      val pool  = newPool
      val mine  = Vector(held(pool, 5 * Mib), held(pool, 3 * Mib))
      mine.foreach(_.claimFor("a") shouldBe true)
      pool.ownerHeld("a") shouldBe 8 * Mib
      val over = held(pool, Least)
      over.claimFor("a") shouldBe false
      held(pool, 3 * Mib).claimFor("b") shouldBe true
      mine.head.releaseSlot()
      over.claimFor("a") shouldBe false
      mine.head.release()
      mine.head.release()
      pool.ownerHeld("a") shouldBe 3 * Mib
      over.claimFor("a") shouldBe true
      pool.ownerHeld("a") shouldBe 3 * Mib + Least
    }

    "let 128 small bodies wait" in {
      val pool  = newPool
      val holds = (1 to 129).map(n => admit(pool, s"net$n"))
      holds.map(_.claimFor("a")).count(identity) shouldBe 128
      holds.foreach(_.release())
      pool.ownerHeld("a") shouldBe 0L
      pool.bytes.inUse shouldBe 0L
    }
  }
}
