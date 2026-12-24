package com.helio.api.routes.sources

import com.helio.api.JsonProtocols
import com.helio.api.protocols.sources.{DataSourceResponse, UpdateDataSourceRequest}
import com.helio.api.routes.pipelines.{PipelineApplyProposalSpecBase, WideSchemaReadFixture}
import com.helio.domain.connectors.{PrincipalSlots, SchemaSiblings, SchemaUnit, SchemaUnits}
import com.helio.domain.engine.{SchemaField, SchemaReadLimits, SourceReadLimits}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, Page, PagedResult, UserId}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository.SchemaParseCounters
import com.helio.services.sources.{DataSourceService, SourceColumns, SourceListing}
import com.helio.testsupport.{RecordingRowsPool, StoredColumns}
import com.helio.infrastructure.storage.LocalFileSystem
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpEntity, HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.apache.pekko.stream.scaladsl.Sink
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2239 D5 (tasks 3.1, 3.4): the sources list and the rename answer over wide column lists. The bodies are byte for byte what the strict response of the
 *  same sources would be; an ordinary page takes nothing from the pool; a wide one claims once, before it answers, and gives the claim back; a source that
 *  changes, grows or goes away before its batch was read fails the response. */
class SourceListWideSpec extends PipelineApplyProposalSpecBase with WideSchemaReadFixture with Eventually with JsonProtocols {

  override protected val userId = "00000000-0000-0000-0000-00000000239c"

  private val pool = new RecordingRowsPool(64L * 1024L * 1024L)

  override protected def schemaUnits: SchemaUnits = pool.units()

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(30, Seconds), Span(100, Millis))

  private implicit val routeTimeout: RouteTestTimeout = RouteTestTimeout(60.seconds)

  /** More than one batch of 50,000 columns. */
  private val Columns = 60000

  private lazy val repo = new DataSourceRepository(systemDb)

  private val batchReads = new AtomicInteger(0)

  private var wideId   = ""
  private var narrowId = ""

  override def beforeAll(): Unit = {
    super.beforeAll()
    // Entries with and without a recorded nullability, so each kind's own reading of an unrecorded one shows.
    narrowId = seed("list-csv", "csv", """{"path":"a.csv"}""", """'[{"name":"a","type":"string"},{"name":"ü \"q\" 😀","type":"integer","nullable":false}]'::jsonb""")
    seed("list-text", "text", """{"path":"a.txt"}""", """'[{"name":"content","type":"string-body"}]'::jsonb""")
    seed("list-empty", "dataset", "{}", "'[]'::jsonb")
    wideId = seed("list-wide-csv", "csv", """{"path":"w.csv"}""",
      s"""(SELECT jsonb_agg(CASE WHEN i % 2 = 0 THEN jsonb_build_object('name', 'w' || i, 'type', 'integer')
                                  ELSE jsonb_build_object('name', 'w' || i, 'type', 'integer', 'nullable', false) END ORDER BY i)
           FROM generate_series(1, $Columns) AS g(i))""")
    // A wide list whose names end a segment before its column count does (6,000,000 characters), and an ordinary-width list too long in names to be held.
    seed("list-long-names", "dataset", "{}", named(30000, 200))
    seed("list-packed", "dataset", "{}", named(10000, 100))
  }

  private def named(columns: Int, length: Int): String =
    s"""(SELECT jsonb_agg(jsonb_build_object('name', repeat('n', $length - 6) || lpad(i::text, 6, '0'), 'type', 'integer') ORDER BY i)
        FROM generate_series(1, $columns) AS g(i))"""

  private def seed(name: String, kind: String, config: String, schema: String): String = {
    val id = UUID.randomUUID().toString
    await(systemDb.withSystemContext(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
             VALUES ($id::uuid, $name, $kind, $config::jsonb, $userId::uuid, now(), now(), #$schema)"""
    ))
    id
  }

  private def user = AuthenticatedUser(UserId(userId))

  private def expectedResponse(id: String): DataSourceResponse = {
    val source = await(repo.findByIdOwned(DataSourceId(id), user)).get
    DataSourceResponse.fromDomain(source, await(StoredColumns.of(repo, DataSourceId(id))(system.dispatcher)))
  }

  private def expectedPage(): String = {
    val rows  = await(repo.findAll(user.id, Page(0, 200)))
    val items = rows.items.map(ds => expectedResponse(ds.id.value))
    PagedResult(items, rows.total, 0, 200).toJson.compactPrint
  }

  private def list: HttpRequest = Get("/api/data-sources?limit=200").addHeader(sessionCookie).addHeader(csrfHeader)
  private def rename(id: String, name: String): HttpRequest =
    Patch(s"/api/data-sources/$id", json(s"""{"name":"$name"}""")).addHeader(sessionCookie).addHeader(csrfHeader)

  private def restored(): Unit = { eventually(pool.inUse shouldBe 0L); pool.limitTo(None); pool.resetPeak() }

  "a page with a wide source" should {
    "be streamed, byte for byte the strict response, under one claim that is given back" in {
      pool.resetPeak()
      list ~> routes ~> check {
        status shouldBe StatusCodes.OK
        response.entity shouldBe a[HttpEntity.Chunked]
        responseAs[String] shouldBe expectedPage()
      }
      // The charge is one full batch whatever the widths are.
      pool.peak should be >= SchemaReadLimits.heldBytes(SchemaReadLimits.ListBatchColumns, SchemaReadLimits.ListBatchNameChars)
      restored()
    }

    "answer a rename the same way" in {
      rename(wideId, "list-wide-renamed") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        response.entity shouldBe a[HttpEntity.Chunked]
        responseAs[String] shouldBe expectedResponse(wideId).toJson.compactPrint
      }
      restored()
    }

    "be refused busy on a full pool before any byte of it" in {
      pool.limitTo(Some(0L))
      list ~> routes ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        responseAs[String] should include(SourceReadLimits.SourceRowsBusyMessage)
      }
      restored()
    }

    "give the claim back when the client goes away" in {
      list ~> routes ~> check {
        status shouldBe StatusCodes.OK
        pool.inUse should be > 0L
        await(response.entity.dataBytes.take(1).runWith(Sink.ignore))
      }
      eventually(pool.inUse shouldBe 0L)
      restored()
    }
  }

  "a rename of a wide source on a full pool" should {
    "be refused busy and save nothing" in {
      def row = await(repo.findByIdOwned(DataSourceId(wideId), user)).get
      val before = row
      pool.limitTo(Some(0L))
      rename(wideId, "list-wide-refused") ~> routes ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        responseAs[String] should include(SourceReadLimits.SourceRowsBusyMessage)
      }
      (row.name, row.updatedAt) shouldBe ((before.name, before.updatedAt))
      restored()
    }
  }

  "a badly shaped stored list on the page" should {
    "still fail the request, as the whole-row read did" in {
      val id = seed("list-bad", "dataset", "{}", """'[{"name":"a"}]'::jsonb""")
      try list ~> routes ~> check(status shouldBe StatusCodes.InternalServerError)
      finally { await(systemDb.withSystemContext(sqlu"DELETE FROM data_sources WHERE id = $id")); () }
      restored()
    }
  }

  "an ordinary rename" should {
    "be an ordinary response on a full pool, byte for byte the same" in {
      pool.limitTo(Some(0L))
      rename(narrowId, "list-csv-renamed") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        response.entity shouldBe a[HttpEntity.Strict]
        responseAs[String] shouldBe expectedResponse(narrowId).toJson.compactPrint
      }
      pool.peak shouldBe 0L
      restored()
    }
  }

  private def service: DataSourceService = {
    import scala.concurrent.ExecutionContext.Implicits.global
    implicit val typed: ActorSystem[Nothing] = system.toTyped
    new DataSourceService(repo, new LocalFileSystem(newTempDir("helio-list-wide")))
  }

  private def openListing(unit: SchemaUnit): SourceListing =
    Await.result(service.listWithColumns(user, Page(0, 200), None, unit), 60.seconds).getOrElse(fail("expected a listing"))

  private def listUnit() = new SchemaUnit(new RecordingRowsPool(256L * 1024L * 1024L), "list", new PrincipalSlots(4), new SchemaSiblings)

  /** The segments of `id`'s list, read one after the other from a listing. */
  private def segment(listing: SourceListing, id: String, from: Int): Vector[SchemaField] =
    listing.items.find(_.source.id.value == id).get.columns match {
      case SourceColumns.Ranged(length, version) => await(listing.readRange(DataSourceId(id), version, length, from))
      case other                                 => fail(s"expected a segmented list, got $other")
    }

  "a wide list with long names" should {
    "be read in segments that end once the names fill them, and an ordinary-width one as a whole list in a batch" in {
      val unit = listUnit()
      try {
        val listing = openListing(unit)
        def byName(name: String) = listing.items.find(_.source.name == name).get
        val long = byName("list-long-names").source.id.value
        val head = segment(listing, long, 0)
        head.size shouldBe (SchemaReadLimits.ListBatchNameChars / 200).toInt
        segment(listing, long, head.size).size shouldBe 30000 - head.size
        byName("list-packed").columns shouldBe a[SourceColumns.Packed]
      } finally unit.close()
    }
  }

  "a list of few columns whose names exceed one batch" should {
    /** The name characters each read of `id`'s list returns, whichever way the listing reads it. */
    def readSizes(listing: SourceListing, id: String): Seq[Long] = {
      def chars(fields: Vector[SchemaField]): Long = fields.iterator.map(_.name.length.toLong).sum
      listing.items.find(_.source.id.value == id).get.columns match {
        case SourceColumns.Packed(batch, position) => Seq(chars(await(listing.readBatch(batch))(position)))
        case SourceColumns.Ranged(length, _) =>
          val read = Iterator.unfold(0)(from => Option.when(from < length) { val s = segment(listing, id, from); (s, from + s.size) })
          read.map(chars).toSeq
        case SourceColumns.Held(fields) => Seq(chars(fields))
      }
    }

    def withLongList(body: String => Unit): Unit = {
      val id = seed("list-few-long", "dataset", "{}", named(10000, 500)) // 5,000,000 name characters in 10,000 columns
      try body(id)
      finally { await(systemDb.withSystemContext(sqlu"DELETE FROM data_sources WHERE id = $id")); () }
    }

    def bounded(sizes: Seq[Long]): Unit = {
      sizes.sum shouldBe 5000000L
      sizes.max should be <= SchemaReadLimits.ListBatchNameChars + 500
    }

    "be answered byte for byte on the list, no read of it past the name bound" in withLongList { id =>
      list ~> routes ~> check(responseAs[String] shouldBe expectedPage())
      val unit = listUnit()
      try bounded(readSizes(openListing(unit), id))
      finally unit.close()
      restored()
    }

    "be answered byte for byte on a rename, no read of it past the name bound" in withLongList { id =>
      rename(id, "list-few-long-renamed") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String] shouldBe expectedResponse(id).toJson.compactPrint
      }
      val unit = listUnit()
      try {
        val renamed = await(service.renameWithColumns(DataSourceId(id), UpdateDataSourceRequest(Some("list-few-long-again")), user, unit))
        bounded(readSizes(renamed.getOrElse(fail("expected a listing")), id))
      } finally unit.close()
      restored()
    }
  }

  private def afterItStarted(change: String => Unit): Unit = {
    val id   = seed("list-changing", "dataset", "{}",
      s"""(SELECT jsonb_agg(jsonb_build_object('name', 'c' || i, 'type', 'integer') ORDER BY i) FROM generate_series(1, $Columns) AS g(i))""")
    val unit = listUnit()
    try {
      val listing = openListing(unit)
      val first   = segment(listing, id, 0)
      first.size shouldBe SchemaReadLimits.ListBatchColumns
      change(id)
      an[IllegalStateException] should be thrownBy segment(listing, id, first.size)
    } finally {
      unit.close()
      await(systemDb.withSystemContext(sqlu"DELETE FROM data_sources WHERE id = $id"))
      ()
    }
  }

  "a source that changes after the response started" should {
    "fail the next batch when it is rewritten" in afterItStarted { id =>
      await(systemDb.withSystemContext(
        sqlu"""UPDATE data_sources SET inferred_schema = '[{"name":"x","type":"string"}]'::jsonb, updated_at = now() WHERE id = $id"""
      ))
      ()
    }

    "fail the next batch when it grows" in afterItStarted { id =>
      await(systemDb.withSystemContext(
        sqlu"""UPDATE data_sources SET inferred_schema = inferred_schema || '[{"name":"more","type":"string"}]'::jsonb, updated_at = now() WHERE id = $id"""
      ))
      ()
    }

    "fail the next batch when it is deleted" in afterItStarted { id =>
      await(systemDb.withSystemContext(sqlu"DELETE FROM data_sources WHERE id = $id"))
      ()
    }
  }

  "an entry that does not map in a wide list" should {
    "fail the stream when its segment is read, not before the response starts" in {
      // Only a write outside the application can make one.
      val id = seed("list-wide-bad", "dataset", "{}",
        s"""(SELECT jsonb_agg(CASE WHEN i = 30000 THEN '{"name":"x"}'::jsonb ELSE jsonb_build_object('name', 'c' || i, 'type', 'integer') END ORDER BY i)
             FROM generate_series(1, $Columns) AS g(i))""")
      val unit = listUnit()
      try an[IllegalStateException] should be thrownBy segment(openListing(unit), id, 0)
      finally {
        unit.close()
        await(systemDb.withSystemContext(sqlu"DELETE FROM data_sources WHERE id = $id"))
        ()
      }
    }
  }
}
