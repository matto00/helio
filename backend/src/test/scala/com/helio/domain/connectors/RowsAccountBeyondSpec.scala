package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}

/** HEL-2346: the bytes a rows account holds beside its kept rows: where they come from, where they go back to, and the reserve it holds
 *  for them. */
class RowsAccountBeyondSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private def unit(capacity: Long, group: Boolean = false) = {
    val pool = new WeightedReadPool(capacity)
    (pool, new RowsHold(pool, ClaimBudget.perClaim(100.millis), group))
  }

  private def open(hold: RowsHold, claim: Long) = Await.result(hold.claimAndOpen(claim), 5.seconds).get

  "Bytes beyond an account's kept rows" should {

    "come from its own unused share first, then the pool, and go back in the reverse order" in {
      val (pool, hold) = unit(1000)
      val account      = open(hold, 300)
      account.holdBeyond(200) shouldBe true
      pool.inUse shouldBe 300L
      account.holdBeyond(500) shouldBe true
      pool.inUse shouldBe 500L
      account.holdBeyond(250) shouldBe true
      pool.inUse shouldBe 300L
      account.holdBeyond(0) shouldBe true
      pool.inUse shouldBe 300L
      account.settle()
      pool.inUse shouldBe 0L
    }

    "leave the reserve set aside for the reader, which its first charge ends" in {
      val (pool, hold) = unit(1000)
      val account      = open(hold, 300)
      account.setAside(300)
      account.holdBeyond(100) shouldBe true
      pool.inUse shouldBe 400L // none of the allotment was used
      account.charge(300) shouldBe true
      pool.inUse shouldBe 400L // the reserve was there for it
      account.charge(50) shouldBe true
      pool.inUse shouldBe 450L
    }

    "not be counted twice by a later charge when they came from the allotment" in {
      val (pool, hold) = unit(1000)
      val account      = open(hold, 300)
      account.holdBeyond(300) shouldBe true
      account.charge(100) shouldBe true
      pool.inUse shouldBe 400L
      account.holdBeyond(0) shouldBe true
      account.settle()
      pool.inUse shouldBe 100L
    }

    "be refused with nothing changed when there is no room" in {
      val (pool, hold) = unit(400)
      val account      = open(hold, 300)
      account.holdBeyond(401) shouldBe false
      pool.inUse shouldBe 300L
      account.holdBeyond(400) shouldBe true
      pool.inUse shouldBe 400L
    }

    "in a run of two roots, come from the share the other root does not use" in {
      val (pool, hold) = unit(1000, group = true)
      Await.result(hold.claim(1000), 5.seconds) shouldBe true
      val first  = open(hold, 400)
      val second = open(hold, 400)
      second.holdBeyond(600) shouldBe true // 400 of its own, 200 of the unit's free share
      first.holdBeyond(401) shouldBe false
      second.holdBeyond(0) shouldBe true
      first.holdBeyond(600) shouldBe true
      first.settle()
      second.settle()
      pool.inUse shouldBe 1000L // a run's group keeps its claim until it closes
      hold.close()
      pool.inUse shouldBe 0L
    }

    "start a waiting root when what they give back to the run's free share covers its claim" in {
      val (pool, hold) = unit(1000, group = true)
      Await.result(hold.claim(1000), 5.seconds) shouldBe true
      val first   = open(hold, 300)
      val second  = open(hold, 300)
      val waiting = hold.claimAndOpen(500)
      first.holdBeyond(700) shouldBe true // 300 of its own and the 400 free
      second.settle()                     // 300 free: not yet enough
      waiting.isCompleted shouldBe false
      first.holdBeyond(0) shouldBe true
      waiting.isCompleted shouldBe true
      Await.result(waiting, 5.seconds).get.settle()
      first.settle()
      hold.close()
      pool.inUse shouldBe 0L
    }

    "be gone once the account is settled or the unit closed" in {
      val (pool, hold) = unit(1000)
      val account      = open(hold, 300)
      account.holdBeyond(500) shouldBe true
      account.settle()
      pool.inUse shouldBe 0L
      account.holdBeyond(100) shouldBe false
      account.holdBeyond(0) shouldBe true

      val (other, closing) = unit(1000)
      val late             = open(closing, 300)
      late.holdBeyond(500) shouldBe true
      closing.close()
      other.inUse shouldBe 0L
      late.holdBeyond(900) shouldBe false
      late.holdBeyond(0) shouldBe true
      late.settle()
      other.inUse shouldBe 0L
    }

    "start from a reserve raised before the connection opens, without waiting" in {
      val (pool, hold) = unit(1000, group = true)
      Await.result(hold.claim(1000), 5.seconds) shouldBe true
      val large = open(hold, 900)
      large.charge(900) shouldBe true
      large.settle()
      val short = open(hold, 300) // only 100 is free: a root that runs alone takes what there is
      short.raiseTo(100) shouldBe true
      short.raiseTo(101) shouldBe false
      pool.inUse shouldBe 1000L
    }
  }
}
