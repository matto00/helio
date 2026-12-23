package com.helio.domain.connectors

import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import com.helio.domain.model.EphemeralRestConfig
import com.helio.testkit.HelioRouteTest
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._

import scala.concurrent.Future

/** HEL-2215 task 3.5 (stage 4): the REST driver's inference charges the unit it is HANDED (not a fallback unit over the shared pool), and a
 *  phase's charges come back when the phase ends. A pool just above the up-front claim cannot fit any column charge, so only the handed unit's
 *  own pool can refuse: a fallback to the shared (production-sized) pool would succeed. */
class RestSchemaUnitChargeSpec extends AnyWordSpec with Matchers with ScalaFutures with HelioRouteTest {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  override implicit val patienceConfig: PatienceConfig    = PatienceConfig(Span(10, Seconds), Span(20, Millis))

  // Wide enough that its column charge exceeds the up-front claim (the claim itself covers a narrow reply).
  private val row    = JsObject((1 to 6000).map(i => f"column$i%05d" -> JsNumber(i)).toMap)
  private val Wide   = (20000, 1000000L)
  private val driver = new RestApiConnectorDriver(Some(_ => Future.successful(Right(JsArray(row, row)))))
  private val config = EphemeralRestConfig(url = "https://rest.test/rows")

  /** A unit over a pool that holds the up-front claim and nothing more. */
  private def tightUnit(): (WeightedReadPool, SchemaUnit) = {
    val pool = new WeightedReadPool(SchemaReadLimits.SchemaClaimBytes + 1024L)
    (pool, new SchemaUnit(pool, "u1", new PrincipalSlots(4), new SchemaSiblings))
  }

  "the REST driver's inference" should {
    "charge the handed unit's own pool: a pool with no room for the column charge refuses it too wide, and nothing stays held" in {
      val (pool, unit) = tightUnit()
      val result       = driver.inferSchemaEphemeral(config, unit).futureValue
      result shouldBe Left(SchemaReadLimits.TooWideMessage) // larger than the handed unit's whole pool
      unit.close()
      pool.inUse shouldBe 0L
    }

    "succeed on the same input with a roomy unit, and hold the schema until the unit closes" in {
      val pool = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes)
      val unit = new SchemaUnit(pool, "u1", new PrincipalSlots(4), new SchemaSiblings)
      driver.inferSchemaEphemeral(config, unit).futureValue.isRight shouldBe true
      pool.inUse should be > SchemaReadLimits.SchemaClaimBytes
      unit.close()
      pool.inUse shouldBe 0L
    }
  }

  "a releasing phase" should {
    "give back every charge made inside it when its future completes, while the claim and earlier charges stay" in {
      val pool = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes)
      val unit = new SchemaUnit(pool, "u1", new PrincipalSlots(4), new SchemaSiblings)
      unit.open().futureValue shouldBe Right(())
      unit.schemaCharge().around(Wide._1, Wide._2)(())
      val before = pool.inUse
      unit.releasingPhase(Future { unit.schemaCharge().around(Wide._1, Wide._2)(()); pool.inUse }).futureValue should be > before
      pool.inUse shouldBe before
      unit.close()
      pool.inUse shouldBe 0L
    }

    "give the phase's charges back even when the phase fails" in {
      val pool = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes)
      val unit = new SchemaUnit(pool, "u1", new PrincipalSlots(4), new SchemaSiblings)
      unit.open().futureValue
      val before = pool.inUse
      unit.releasingPhase(Future { unit.schemaCharge().around(Wide._1, Wide._2)(()); throw new IllegalStateException("boom") }).failed.futureValue.getMessage shouldBe "boom"
      pool.inUse shouldBe before
      unit.close()
    }
  }
}
