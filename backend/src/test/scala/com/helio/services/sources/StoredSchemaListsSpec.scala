package com.helio.services.sources

import com.helio.api.routes.pipelines.PipelineApplyProposalSpecBase
import com.helio.domain.connectors.{PrincipalSlots, SchemaSiblings, SchemaUnit}
import com.helio.domain.engine.{SchemaField, SchemaReadLimits, SourceReadLimits}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, UserId}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import com.helio.infrastructure.persistence.sources.DataSourceRepository.SchemaParseCounters
import com.helio.services.ServiceError
import com.helio.testsupport.RecordingRowsPool
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{Await, Future}
import scala.concurrent.duration._

/** HEL-2239 D3/D4: one step's stored-list reads: the floor, the one claim above it (sized from all of the step's sources, each once), its release on every
 *  outcome, the too-wide and busy refusals, and what a missing source means. The claim is taken through an OPEN unit over a small injected pool, as inside a
 *  request. */
class StoredSchemaListsSpec extends PipelineApplyProposalSpecBase {

  override protected val userId = "00000000-0000-0000-0000-00000000239e"

  private val MiB        = 1048576L
  private val Wide       = 25000 // above the floor's 20,000 columns
  private val WideBytes  = SchemaReadLimits.heldBytes(Wide, 16L * Wide)
  private lazy val repo  = new DataSourceRepository(systemDb)
  private lazy val lists = new StoredSchemaLists(repo)
  private def owned      = SchemaScope.Owned(AuthenticatedUser(UserId(userId)))

  private lazy val wideA   = DataSourceId(seedStoredSchemaSource("lists-wide-a", Wide))
  private lazy val wideB   = DataSourceId(seedStoredSchemaSource("lists-wide-b", Wide))
  private lazy val narrow  = DataSourceId(seedStoredSchemaSource("lists-narrow", 10))
  private lazy val foreign = DataSourceId(seedStoredSchemaSource("lists-foreign", 10, owner = otherId))

  private val reads = new AtomicInteger(0)

  override def beforeAll(): Unit = {
    super.beforeAll()
    SchemaParseCounters.projectedReadHook = (_, owner) => if (owner == userId || owner == otherId) { reads.incrementAndGet(); () }
    Seq(wideA, wideB, narrow, foreign)
  }

  override def afterAll(): Unit = {
    SchemaParseCounters.projectedReadHook = (_, _) => ()
    super.afterAll()
  }

  /** An open unit over `pool`: its claims beside itself never wait. */
  private def openUnit(pool: RecordingRowsPool): SchemaUnit = {
    val unit = new SchemaUnit(pool, "lists", new PrincipalSlots(4), new SchemaSiblings)
    Await.result(unit.open(), 5.seconds) shouldBe Right(())
    unit
  }

  private def run(unit: SchemaUnit, refs: StoredSchemaRef*)(
      f: StoredSchemaLookup => Future[Either[ServiceError, String]] = _ => Future.successful(Right("ran"))
  ): Either[ServiceError, String] = Await.result(lists.withLists(refs.toVector, unit)(f), 60.seconds)

  private def refused(result: Either[ServiceError, String]): String = result.left.map(_.message).swap.getOrElse(fail("expected a refusal"))

  private def closed(unit: SchemaUnit, pool: RecordingRowsPool): Unit = {
    unit.close()
    pool.inUse shouldBe 0L
  }

  "a step of ordinary size" should {
    "take no claim, even on a full pool, and read its lists" in {
      val pool = new RecordingRowsPool(64 * MiB)
      val unit = openUnit(pool)
      pool.limitTo(Some(pool.inUse))
      var seen = 0
      run(unit, StoredSchemaRef(narrow, owned)) { found => seen = found.get(narrow, owned).map(_.size).getOrElse(-1); Future.successful(Right("ran")) } shouldBe Right("ran")
      seen shouldBe 10
      pool.refusals shouldBe 0
      closed(unit, pool)
    }
  }

  "a step above the floor" should {
    "hold ONE claim for all of its sources while the step runs, each counted and read once however it is named, and give it back after" in {
      val pool   = new RecordingRowsPool(64 * MiB)
      val unit   = openUnit(pool)
      val before = pool.inUse
      var during = 0L
      reads.set(0)
      val result = run(unit, StoredSchemaRef(wideA, owned), StoredSchemaRef(wideA, SchemaScope.Internal), StoredSchemaRef(narrow, SchemaScope.Internal)) { found =>
        during = pool.inUse
        Future.successful(Right(Seq(found.get(wideA, owned), found.get(wideA, SchemaScope.Internal), found.get(narrow, SchemaScope.Internal)).map(_.map(_.size)).mkString(",")))
      }
      result shouldBe Right(s"Some($Wide),Some($Wide),Some(10)")
      reads.get shouldBe 2 // wideA once, narrow once
      during - before shouldBe SchemaReadLimits.heldBytes(Wide + 10, 16L * (Wide + 10))
      pool.inUse shouldBe before
      closed(unit, pool)
    }

    "be refused busy without reading a list when the pool has no room, and too wide when it could never fit" in {
      val pool = new RecordingRowsPool(64 * MiB)
      val unit = openUnit(pool)
      pool.limitTo(Some(pool.inUse + MiB))
      reads.set(0)
      refused(run(unit, StoredSchemaRef(wideA, owned))()) shouldBe SourceReadLimits.SourceRowsBusyMessage
      reads.get shouldBe 0
      closed(unit, pool)

      val small = new RecordingRowsPool(WideBytes + MiB / 2)
      val alone = openUnit(small) // the unit holds its own claim, so the estimate cannot fit beside it: own charges
      refused(run(alone, StoredSchemaRef(wideA, owned))()) shouldBe SchemaReadLimits.TooWideMessage
      refused(run(alone, StoredSchemaRef(wideA, owned), StoredSchemaRef(wideB, owned))()) shouldBe SchemaReadLimits.TooWideMessage
      reads.get shouldBe 0
      closed(alone, small)
    }

    "give the claim back when the step fails" in {
      val pool = new RecordingRowsPool(64 * MiB)
      val unit = openUnit(pool)
      val before = pool.inUse
      an[IllegalStateException] should be thrownBy run(unit, StoredSchemaRef(wideA, owned))(_ => throw new IllegalStateException("step"))
      pool.inUse shouldBe before
      closed(unit, pool)
    }
  }

  "a source that is not there" should {
    "answer its own error when it has one, read nothing, and be simply absent otherwise" in {
      val pool  = new RecordingRowsPool(64 * MiB)
      val unit  = openUnit(pool)
      val gone  = DataSourceId(UUID.randomUUID().toString)
      val error = ServiceError.NotFound("root gone")
      reads.set(0)
      run(unit, StoredSchemaRef(narrow, owned), StoredSchemaRef(gone, owned, Some(error)))() shouldBe Left(error)
      run(unit, StoredSchemaRef(foreign, owned, Some(error)))() shouldBe Left(error)
      reads.get shouldBe 0
      run(unit, StoredSchemaRef(gone, owned), StoredSchemaRef(foreign, owned), StoredSchemaRef(narrow, owned)) { found =>
        Future.successful(Right(Seq(found.get(gone, owned), found.get(foreign, owned), found.get(narrow, owned)).map(_.map(_.size)).mkString(",")))
      } shouldBe Right("None,None,Some(10)")
      closed(unit, pool)
    }
  }

  "a badly shaped stored list" should {
    "still fail the step, as the whole-row read did" in {
      val id = UUID.randomUUID().toString
      Await.result(systemDb.withSystemContext(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
               VALUES ($id::uuid, 'lists-bad', 'dataset', '{}'::jsonb, $userId::uuid, now(), now(), '[{"name":"a"}]'::jsonb)"""
      ), 30.seconds)
      val pool = new RecordingRowsPool(64 * MiB)
      val unit = openUnit(pool)
      an[Exception] should be thrownBy run(unit, StoredSchemaRef(DataSourceId(id), owned))()
      closed(unit, pool)
    }
  }

  "a source read with its list attached" should {
    "charge the request's unit and keep the charge until the unit closes, and be not found for another user" in {
      val pool = new RecordingRowsPool(64 * MiB)
      val unit = openUnit(pool)
      val ds   = Await.result(repo.findByIdOwned(wideA, AuthenticatedUser(UserId(userId))), 30.seconds).get
      ds.inferredSchema shouldBe empty
      Await.result(lists.held(ds, owned, unit), 60.seconds).map(_.inferredSchema.size) shouldBe Right(Wide)
      pool.inUse should be >= WideBytes
      Await.result(lists.held(ds, SchemaScope.Owned(AuthenticatedUser(UserId(otherId))), unit), 30.seconds) shouldBe Left(ServiceError.NotFound("Data source not found"))
      closed(unit, pool)
    }
  }

  "a list the request already holds" should {
    "be answered from it, neither read nor claimed, and only in a view its owner is visible in" in {
      val pool = new RecordingRowsPool(64 * MiB)
      val unit = openUnit(pool)
      pool.limitTo(Some(pool.inUse))
      val field = SchemaField("held", "string")
      val held  = HeldColumns(Map(wideB -> (UserId(userId) -> Vector(field))))
      val other = SchemaScope.OwnedBy(UserId(otherId))
      reads.set(0)
      var answered = Seq.empty[Option[Vector[SchemaField]]]
      Await.result(lists.withLists(Vector(StoredSchemaRef(wideB, owned), StoredSchemaRef(wideB, SchemaScope.Internal), StoredSchemaRef(wideB, other)), unit, held) { found =>
        answered = Seq(found.get(wideB, owned), found.get(wideB, SchemaScope.Internal), found.get(wideB, other))
        Future.successful(Right("ran"))
      }, 30.seconds) shouldBe Right("ran")
      answered shouldBe Seq(Some(Vector(field)), Some(Vector(field)), None) // the other owner's view does not see the source
      reads.get shouldBe 0
      closed(unit, pool)
    }
  }
}
