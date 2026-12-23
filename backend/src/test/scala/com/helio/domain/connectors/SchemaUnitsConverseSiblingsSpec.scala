package com.helio.domain.connectors

import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import org.scalatest.concurrent.{Eventually, ScalaFutures}
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Promise

/** HEL-2215 D3e (round-6 CR1), task 3.5 (c): the converse route runs every `tool_use` block of a hop concurrently, each through
 *  `SchemaUnits.scopedIn(user, siblings)` with the executor's ONE registry. The call that opens while another call of the request is open takes its
 *  claim without waiting (C3): a pool with room for one claim refuses it busy at once. With the registry removed (each call its own, as before D3e) the
 *  second call would take the first call's place in line and wait out the request's budget, which the elapsed check below separates. */
class SchemaUnitsConverseSiblingsSpec extends AnyWordSpec with Matchers with ScalaFutures with Eventually {

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(15, Seconds))

  private def oneClaimPool(): WeightedReadPool = new WeightedReadPool(SchemaReadLimits.SchemaClaimBytes + SchemaReadLimits.SchemaClaimBytes / 2)

  "two tool calls of one converse hop" should {
    "never wait: the second is refused busy at once while the first holds its claim, and the pool is whole when both complete" in {
      val pool     = oneClaimPool()
      val units    = new SchemaUnits(pool, new PrincipalSlots(10))
      val siblings = new SchemaSiblings
      val release  = Promise[Unit]()
      val first    = units.scopedIn("u1", siblings, RequestWindow.starting(SchemaUnit.ConverseRequestTimeout))(unit => unit.open().flatMap(r => release.future.map(_ => r)))
      eventually(pool.inUse should be > 0L)
      val started = System.nanoTime()
      val second  = units.scopedIn("u1", siblings, RequestWindow.starting(SchemaUnit.ConverseRequestTimeout))(_.open()).futureValue
      val elapsed = (System.nanoTime() - started) / 1000000L
      second shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      withClue(s"the second sibling took ${elapsed} ms: a sibling that waits takes the request's whole claim budget: ")(elapsed should be < 2000L)
      release.success(())
      first.futureValue shouldBe Right(())
      eventually(pool.inUse shouldBe 0L)
    }

    "release a call's unit at its completion, so a later call of the same request may take the claim again" in {
      val pool     = oneClaimPool()
      val units    = new SchemaUnits(pool, new PrincipalSlots(10))
      val siblings = new SchemaSiblings
      units.scopedIn("u1", siblings, RequestWindow.starting(SchemaUnit.ConverseRequestTimeout))(_.open()).futureValue shouldBe Right(())
      pool.inUse shouldBe 0L
      units.scopedIn("u1", siblings, RequestWindow.starting(SchemaUnit.ConverseRequestTimeout))(_.open()).futureValue shouldBe Right(())
      pool.inUse shouldBe 0L
    }
  }

}
