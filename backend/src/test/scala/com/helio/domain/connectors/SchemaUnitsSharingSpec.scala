package com.helio.domain.connectors

import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.ExecutionContext.Implicits.global

/** HEL-2215: every unit one [[SchemaUnits]] opens shares ITS pool and ITS per-user slot table. The pool and the slots are strict constructor
 *  parameters: taken by name, a caller passing `new WeightedReadPool(..)` got a fresh pool for every unit, so nothing was gated (a false
 *  nested100k16 out-of-memory came from it). The pool and slots here are built INLINE on purpose: only a strict parameter evaluates them once. */
class SchemaUnitsSharingSpec extends AnyWordSpec with Matchers with ScalaFutures {

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(5, Seconds))

  "two units of one SchemaUnits" should {
    "share one pool: with room for one up-front claim only, the second is refused busy" in {
      val units    = new SchemaUnits(new WeightedReadPool(SchemaReadLimits.SchemaClaimBytes + 1024L), new PrincipalSlots(10))
      val siblings = new SchemaSiblings // a sibling never waits, so a full pool answers at once
      val a        = units.open("u1", siblings)
      val b        = units.open("u2", siblings)
      a.open().futureValue shouldBe Right(())
      b.open().futureValue shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      a.close(); b.close()
    }

    "share one per-user slot table: with one slot, the same user's second unit is refused at once" in {
      val units    = new SchemaUnits(new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes), new PrincipalSlots(1))
      val siblings = new SchemaSiblings
      val a        = units.open("u1", siblings)
      val b        = units.open("u1", siblings)
      a.open().futureValue shouldBe Right(())
      b.open().futureValue shouldBe Left(SourceReadLimits.PerPrincipalBusyMessage)
      a.close(); b.close()
    }
  }
}
