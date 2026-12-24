package com.helio.domain.connectors

import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import org.scalatest.EitherValues
import org.scalatest.concurrent.{Eventually, ScalaFutures}
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.ExecutionContext
import scala.concurrent.duration._

/** HEL-2215 D3, D3b, D3d, D3e, D4, D4a: the request-scoped schema unit over the source rows pool. */
class SchemaUnitSpec extends AnyWordSpec with Matchers with ScalaFutures with EitherValues with Eventually {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(5, Seconds), Span(20, Millis))

  private val MiB = 1048576L

  private def pool(mib: Long) = new WeightedReadPool(mib * MiB)

  private def unit(p: WeightedReadPool, user: String = "u1", slots: PrincipalSlots = new PrincipalSlots(4), siblings: SchemaSiblings = new SchemaSiblings,
                   maxOpen: FiniteDuration = 80.seconds) =
    new SchemaUnit(p, user, slots, siblings, maxOpen = maxOpen)

  "an opened unit" should {
    "take only the small up-front claim, and give everything back on close, exactly once" in {
      val p = pool(352)
      val u = unit(p)
      u.open().futureValue shouldBe Right(())
      p.inUse shouldBe SchemaReadLimits.SchemaClaimBytes
      u.close(); u.close()
      p.inUse shouldBe 0L
    }

    "refuse a charge larger than the whole pool as too wide and one that does not fit the free pool as busy, never waiting" in {
      val p = pool(100)
      val u = unit(p)
      u.open().futureValue
      u.charge(101 * MiB) shouldBe Left(SchemaReadLimits.TooWideMessage)
      val other = new RowsHold(p, ClaimBudget.perClaim(Duration.Zero))
      other.claim(95 * MiB).futureValue shouldBe true
      val started = System.nanoTime()
      u.charge(50 * MiB) shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      (System.nanoTime() - started) should be < 1000000000L
      other.close(); u.close()
      p.inUse shouldBe 0L
    }

    "return a phase charge to the pool when the phase ends, once, before the unit closes" in {
      val p = pool(352)
      val u = unit(p)
      u.open().futureValue
      val phase = u.phase(200 * MiB).value
      p.inUse should be >= 200 * MiB
      phase.release(); phase.release()
      p.inUse shouldBe SchemaReadLimits.SchemaClaimBytes
      u.close()
      p.inUse shouldBe 0L
    }

    "release a build transient when the build returns, even when it throws" in {
      val p = pool(352)
      val u = unit(p)
      u.open().futureValue
      val during = u.build(100 * MiB)(p.inUse).value
      during should be >= 100 * MiB
      p.inUse shouldBe SchemaReadLimits.SchemaClaimBytes
      an[IllegalStateException] should be thrownBy u.build(100 * MiB)(throw new IllegalStateException("x"))
      p.inUse shouldBe SchemaReadLimits.SchemaClaimBytes
      u.close()
    }

    "refuse every charge after close as busy" in {
      val p = pool(352)
      val u = unit(p)
      u.open().futureValue
      u.close()
      u.charge(MiB) shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      u.phase(MiB).left.value shouldBe SourceReadLimits.SourceRowsBusyMessage
    }

    "close itself at the backstop" in {
      val p = pool(352)
      val u = unit(p, maxOpen = 300.millis)
      u.open().futureValue
      eventually { p.inUse shouldBe 0L }
    }

    "hand out a zero-wait run claim budget and SQL claim, taken from the unit's own pool" in {
      val p = pool(352)
      val u = unit(p)
      u.open().futureValue
      u.runClaimBudget().remaining() shouldBe Duration.Zero
      u.sqlRowsClaim.pool should be theSameInstanceAs p
      u.sqlRowsClaim.budget().remaining() shouldBe Duration.Zero
      u.close()
    }

    "leave a unit that was never opened with today's waiting SQL claim and no charge" in {
      val p = pool(352)
      val u = unit(p)
      u.sqlRowsClaim shouldBe SqlRowsClaim.default
      p.inUse shouldBe 0L
    }
  }

  "the unit's inference charge" should {
    val (cols, chars) = (656710, 10721855L)

    "hold the build peak while the list is built, then keep only the held part until the unit closes" in {
      val p = pool(352)
      val u = unit(p)
      u.open().futureValue
      val c      = u.schemaCharge()
      val during = c.around(cols, chars)(p.inUse).value
      during should be >= SchemaReadLimits.buildBytes(cols, chars)
      p.inUse shouldBe SchemaReadLimits.SchemaClaimBytes + SchemaReadLimits.heldBytes(cols, chars)
      u.close()
      p.inUse shouldBe 0L
    }

    "give the held part back when the phase it served ends (dry run, D3b), once" in {
      val p = pool(352)
      val u = unit(p)
      u.open().futureValue
      val c = u.schemaCharge()
      c.around(cols, chars)(())
      c.release(); c.release()
      p.inUse shouldBe SchemaReadLimits.SchemaClaimBytes
      u.close()
    }

    "release the whole build charge when the build throws" in {
      val p = pool(352)
      val u = unit(p)
      u.open().futureValue
      an[IllegalStateException] should be thrownBy u.schemaCharge().around(cols, chars)(throw new IllegalStateException("x"))
      p.inUse shouldBe SchemaReadLimits.SchemaClaimBytes
      u.close()
    }

    // HEL-2239 (own charges): the unit's own first schema is what leaves no room, so a retry could not help: too wide, where it used to say busy.
    "refuse a second Sleeper-sized build while one Sleeper schema is held (two wide roots in one request) as too wide, without building" in {
      val p = pool(352)
      val u = unit(p)
      u.open().futureValue
      u.schemaCharge().around(cols, chars)(()).isRight shouldBe true
      var built = false
      u.schemaCharge().around(cols, chars) { built = true }.left.value shouldBe SchemaReadLimits.TooWideMessage
      built shouldBe false
      u.close()
    }

    "let a Sleeper-sized apply pass on an empty pool of the real size (dry run, write build, save, run rows)" in {
      val p = pool(352)
      val u = unit(p)
      u.open().futureValue
      val dry = u.schemaCharge()
      dry.around(cols, chars)(()).isRight shouldBe true
      dry.release()
      val write = u.schemaCharge()
      write.around(cols, chars)(()).isRight shouldBe true
      val save = u.phase(SchemaReadLimits.saveBytes(cols, chars))
      save.isRight shouldBe true
      save.value.release()
      val runRows = new RowsHold(p, u.runClaimBudget())
      runRows.claim((128.2 * 1.10 * MiB).toLong).futureValue shouldBe true
      runRows.close(); u.close()
      p.inUse shouldBe 0L
    }
  }

  "a user's open units" should {
    "be limited to the slot count: a 5th is refused busy at once while another user proceeds" in {
      val p     = pool(352)
      val slots = new PrincipalSlots(4)
      val open  = (1 to 4).map(_ => unit(p, "u1", slots)).map { u => u.open().futureValue shouldBe Right(()); u }
      unit(p, "u1", slots).open().futureValue shouldBe Left(SourceReadLimits.PerPrincipalBusyMessage)
      unit(p, "u2", slots).open().futureValue shouldBe Right(())
      open.head.close()
      slots.held("u1") shouldBe 3
      unit(p, "u1", slots).open().futureValue shouldBe Right(())
    }
  }

  "sibling units of one request (D3e)" should {
    "never wait: the second is refused busy at once when its claim does not fit, the first may wait" in {
      val smallPool = new WeightedReadPool(SchemaReadLimits.SchemaClaimBytes + SchemaReadLimits.SchemaClaimBytes / 2)
      val siblings  = new SchemaSiblings
      val first     = unit(smallPool, siblings = siblings)
      first.open().futureValue shouldBe Right(())
      val second  = unit(smallPool, siblings = siblings)
      val started = System.nanoTime()
      second.open().futureValue shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      (System.nanoTime() - started) should be < 1000000000L
      first.close()
      unit(smallPool, siblings = siblings).open().futureValue shouldBe Right(())
    }
  }
}
