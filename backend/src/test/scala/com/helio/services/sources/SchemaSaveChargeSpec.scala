package com.helio.services.sources

import com.helio.domain.connectors.{ClaimBudget, PrincipalSlots, RestApiConnectorDriver, RowsHold, SchemaSiblings, SchemaUnit, WeightedReadPool}
import com.helio.domain.engine.{SchemaField, SchemaReadLimits, SourceReadLimits}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.{ColumnsWrite, DataSourceRepository}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.{Eventually, ScalaFutures}
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant
import scala.concurrent.duration.Duration
import scala.concurrent.{ExecutionContext, Future, Promise}

/** HEL-2215 D7 (save sub-charge): the save stage's extra (`saveBytes`: the column's AST, String and UTF-8 send buffer) is a PHASE sub-charge on the
 *  request's unit, taken before the upsert's write and given back when the write completes, for create, config edit (both through
 *  `CreateSourceEnvelope.buildRest`) and refresh. A pool without room for it refuses the save as busy and writes nothing. */
class SchemaSaveChargeSpec extends AnyWordSpec with Matchers with ScalaFutures with Eventually with BeforeAndAfterAll {

  private implicit val system: ActorSystem[Any] = ActorSystem[Any](Behaviors.empty[Any], "schema-save-charge-spec")
  private implicit val ec: ExecutionContext     = system.executionContext
  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(10, Seconds), Span(20, Millis))

  override def afterAll(): Unit = { system.terminate(); super.afterAll() }

  private val Columns = 6000
  private val NameChars = Columns * 11L // "column00001" .. "column06000"
  private val row     = JsObject((1 to Columns).map(i => f"column$i%05d" -> JsNumber(i)).toMap)
  private val driver  = new RestApiConnectorDriver(Some(_ => Future.successful(Right(JsArray(row, row)))))
  private val user    = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000099"))
  private val config  = RestApiConfig(connectorId = "conn-1", endpoint = "/rows")
  private val now     = Instant.now()
  private val source  = RestSource(DataSourceId("00000000-0000-0000-0000-0000000000a1"), "wide", user.id, now, now, config)

  private val save = SchemaReadLimits.saveBytes(Columns, NameChars)

  /** A repository whose write blocks until `gate` completes and records what the pool held while it was in flight. */
  private final class GatedRepo(pool: WeightedReadPool, gate: Future[Unit]) extends DataSourceRepository(null)(ec) {
    @volatile var during: Long = -1L
    @volatile var writes       = 0
    override def upsertInferredSchema(readWith: DataSource, schema: Vector[SchemaField], updatedAt: Instant, user: AuthenticatedUser): Future[ColumnsWrite] = {
      during = pool.inUse; writes += 1
      gate.map(_ => ColumnsWrite.Stored(source.copy(inferredSchema = schema)))
    }
    override def findByIdOwned(id: DataSourceId, user: AuthenticatedUser): Future[Option[DataSource]] = Future.successful(Some(source))
  }

  private def openUnit(pool: WeightedReadPool): SchemaUnit = new SchemaUnit(pool, "u1", new PrincipalSlots(4), new SchemaSiblings)

  "the create and config-edit save (CreateSourceEnvelope.buildRest)" should {
    "hold the save sub-charge while the write is in flight and give it back when the write completes, the schema itself staying held" in {
      val pool = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes)
      val unit = openUnit(pool)
      val gate = Promise[Unit]()
      val repo = new GatedRepo(pool, gate.future)
      val done = CreateSourceEnvelope.buildRest(driver, config, source, now, repo, user, unit)
      eventually(repo.writes shouldBe 1)
      val duringWrite = repo.during
      gate.success(())
      done.futureValue.fetchError shouldBe None
      val afterWrite = pool.inUse
      (duringWrite - afterWrite) shouldBe (save - SchemaReadLimits.SchemaClaimBytes) // the save sub-charge came back; the unit's free claim absorbed its first bytes
      afterWrite should be > SchemaReadLimits.SchemaClaimBytes // the held schema stays until the unit closes
      unit.close()
      pool.inUse shouldBe 0L
    }

    "refuse the save as busy, write nothing and report it in fetchError, when the pool has no room for the sub-charge" in {
      val (pool, unit, other) = squeezed()
      val repo = new GatedRepo(pool, Future.successful(()))
      val resp = CreateSourceEnvelope.buildRest(driver, config, source, now, repo, user, unit).futureValue
      resp.fetchError shouldBe Some(SourceReadLimits.SourceRowsBusyMessage)
      repo.writes shouldBe 0
      unit.close(); other.close()
      pool.inUse shouldBe 0L
    }

    // HEL-2239 (own charges): when what the request itself holds is what leaves no room, a retry cannot help.
    "refuse the save as too wide when the held schema plus the sub-charge exceed the whole pool" in {
      val pool = new WeightedReadPool(wholePool)
      val unit = openUnit(pool)
      val repo = new GatedRepo(pool, Future.successful(()))
      val resp = CreateSourceEnvelope.buildRest(driver, config, source, now, repo, user, unit).futureValue
      resp.fetchError shouldBe Some(SchemaReadLimits.TooWideMessage)
      repo.writes shouldBe 0
      unit.close()
      pool.inUse shouldBe 0L
    }
  }

  /** One byte short of the held schema plus the save sub-charge (the up-front claim is part of what the unit holds); the inference itself fits. */
  private def wholePool: Long = SchemaReadLimits.heldBytes(Columns, NameChars) + save - 1

  /** A pool a lone request would fit, in which another holder leaves this one only [[wholePool]]. */
  private def squeezed(): (WeightedReadPool, SchemaUnit, RowsHold) = {
    wholePool should be >= SchemaReadLimits.buildBytes(Columns, NameChars)
    val pool  = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes)
    val unit  = openUnit(pool)
    val other = new RowsHold(pool, ClaimBudget.perClaim(Duration.Zero))
    other.claim(SourceReadLimits.SourceRowsPoolBytes - wholePool).futureValue shouldBe true
    (pool, unit, other)
  }

  "the refresh save" should {
    "hold the save sub-charge during the write and give it back when the write completes" in {
      val pool = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes)
      val unit = openUnit(pool)
      val gate = Promise[Unit]()
      val repo = new GatedRepo(pool, gate.future)
      val svc  = new SourceService(repo, driver)
      val done = svc.refresh(source.id, user, unit)
      eventually(repo.writes shouldBe 1)
      val duringWrite = repo.during
      gate.success(())
      done.futureValue.isRight shouldBe true
      (duringWrite - pool.inUse) shouldBe (save - SchemaReadLimits.SchemaClaimBytes)
      unit.close()
      pool.inUse shouldBe 0L
    }

    "answer busy and write nothing when the pool has no room for the sub-charge" in {
      val (pool, unit, other) = squeezed()
      val repo     = new GatedRepo(pool, Future.successful(()))
      val result   = new SourceService(repo, driver).refresh(source.id, user, unit).futureValue
      result.isLeft shouldBe true
      result.left.toOption.get.message shouldBe SourceReadLimits.SourceRowsBusyMessage
      repo.writes shouldBe 0
      unit.close(); other.close()
      pool.inUse shouldBe 0L
    }
  }
}
