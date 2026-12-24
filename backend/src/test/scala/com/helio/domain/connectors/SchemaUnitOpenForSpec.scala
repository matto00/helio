package com.helio.domain.connectors

import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import org.scalatest.concurrent.{Eventually, ScalaFutures}
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.ExecutionContext
import scala.concurrent.duration._

/** HEL-2239 D4: [[SchemaUnit.openFor]] and the own-charges rule (what the request already holds plus the new bytes beyond the whole pool is too wide, never
 *  busy: a retry could not help). */
class SchemaUnitOpenForSpec extends AnyWordSpec with Matchers with ScalaFutures with Eventually {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(15, Seconds), Span(20, Millis))

  private val MiB  = 1048576L
  private val Busy = Left(SourceReadLimits.SourceRowsBusyMessage)
  private val Wide = Left(SchemaReadLimits.TooWideMessage)

  private def pool(mib: Long) = new WeightedReadPool(mib * MiB)
  private def unit(p: WeightedReadPool, slots: PrincipalSlots = new PrincipalSlots(4), siblings: SchemaSiblings = new SchemaSiblings) =
    new SchemaUnit(p, "u1", slots, siblings)

  "openFor" should {
    "take the bytes as the unit's one waiting acquisition, and charge them, so a later charge does not spend them again" in {
      val p = pool(352)
      val u = unit(p)
      u.openFor(100 * MiB).futureValue shouldBe Right(())
      p.inUse shouldBe 100 * MiB
      u.heldBytes shouldBe 100 * MiB
      u.charge(10 * MiB) shouldBe Right(())
      p.inUse shouldBe 110 * MiB
      u.close()
      p.inUse shouldBe 0L
    }

    "claim at least the unit's small up-front claim, leaving the rest of it free for the request's charges" in {
      val p = pool(352)
      val u = unit(p)
      u.openFor(1024L).futureValue shouldBe Right(())
      p.inUse shouldBe SchemaReadLimits.SchemaClaimBytes
      u.close()
    }

    "wait for pool room like open does" in {
      val p     = pool(100)
      val other = new RowsHold(p, ClaimBudget.perClaim(Duration.Zero))
      other.claim(90 * MiB).futureValue shouldBe true
      val u      = unit(p)
      val opened = u.openFor(50 * MiB)
      opened.isCompleted shouldBe false
      other.close()
      opened.futureValue shouldBe Right(())
      u.close()
      p.inUse shouldBe 0L
    }

    "be a plain charge on an open unit, and refuse more than the whole pool without opening or taking a slot" in {
      val p     = pool(100)
      val slots = new PrincipalSlots(1)
      unit(p, slots).openFor(101 * MiB).futureValue shouldBe Wide
      p.inUse shouldBe 0L
      val u = unit(p, slots) // the refused one took no slot
      u.open().futureValue shouldBe Right(())
      u.openFor(40 * MiB).futureValue shouldBe Right(())
      p.inUse shouldBe 40 * MiB // the small claim is spent first
      u.close()
      p.inUse shouldBe 0L
    }
  }

  "a state charge (openForState)" should {
    "outlive a releasing phase, and be given back by a check that discards its states, so the apply can charge it again" in {
      val p = pool(100)
      val u = unit(p)
      u.open().futureValue shouldBe Right(())
      u.discardingStates(u.releasingPhase(u.openForState(40 * MiB, 20 * MiB))).futureValue.isRight shouldBe true
      u.stateBytes shouldBe 0L
      u.largestBrief shouldBe 0L
      u.heldBytes shouldBe 0L
      p.inUse shouldBe 0L
      u.releasingPhase(u.openForState(40 * MiB, 20 * MiB)).futureValue.isRight shouldBe true
      u.stateBytes shouldBe 60 * MiB // the parsed part counts until it is released
      u.heldBytes shouldBe 60 * MiB
      u.close()
      p.inUse shouldBe 0L
    }

    "hand its parsed part back to the pool, not to the unit's claim, so a read beside the unit can claim it" in {
      val p    = pool(100)
      val u    = unit(p)
      val part = u.openForState(40 * MiB, 50 * MiB).futureValue.toOption.get
      val read = new RowsHold(p, ClaimBudget.perClaim(Duration.Zero))
      read.claim(30 * MiB).futureValue shouldBe false
      part.release()
      part.release() // once only
      u.heldBytes shouldBe 40 * MiB
      p.inUse shouldBe 40 * MiB
      u.largestBrief shouldBe 50 * MiB
      val beside = new RowsHold(p, ClaimBudget.perClaim(Duration.Zero))
      beside.claim(60 * MiB).futureValue shouldBe true
      beside.close()
      u.close()
      p.inUse shouldBe 0L
    }
  }

  "a charge that cannot fit beside what the unit already holds" should {
    "be too wide, not busy, through openFor and charge alike" in {
      val p = pool(100)
      val u = unit(p)
      u.openFor(60 * MiB).futureValue shouldBe Right(())
      u.charge(50 * MiB) shouldBe Wide
      u.openFor(50 * MiB).futureValue shouldBe Wide
      u.phase(50 * MiB).map(_ => ()) shouldBe Wide
      u.close()
      p.inUse shouldBe 0L
    }

    "stay busy when it would fit a lone request and only another holder is in the way" in {
      val p     = pool(100)
      val u     = unit(p)
      u.openFor(30 * MiB).futureValue shouldBe Right(())
      val other = new RowsHold(p, ClaimBudget.perClaim(Duration.Zero))
      other.claim(60 * MiB).futureValue shouldBe true
      u.charge(50 * MiB) shouldBe Busy
      other.close(); u.close()
      p.inUse shouldBe 0L
    }
  }
}
