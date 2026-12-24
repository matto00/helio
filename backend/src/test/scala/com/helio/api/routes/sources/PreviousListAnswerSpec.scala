package com.helio.api.routes.sources

import com.helio.api.JsonProtocols
import com.helio.api.protocols.sources.DataSourceResponse
import com.helio.api.routes.pipelines.{PipelineApplyProposalSpecBase, WideSchemaReadFixture}
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, UserId}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.sources.SourceConfigEditService
import com.helio.testsupport.{RecordingRowsPool, StoredColumns}
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCode, StatusCodes}
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import scala.concurrent.duration._

/** HEL-2239 D6 (tasks 3.1, 3.4): a file refresh and a config edit answer with the column list the source had before, never an empty one. A wide list is
 *  claimed first where nothing is saved yet (a refusal saves nothing); after a saved edit whose re-read failed it is claimed late, and a refusal says the
 *  edit was saved. */
class PreviousListAnswerSpec extends PipelineApplyProposalSpecBase with WideSchemaReadFixture with Eventually with JsonProtocols {

  override protected val userId = "00000000-0000-0000-0000-00000000239f"

  private val pool = new RecordingRowsPool(16L * 1024L * 1024L)

  override protected def schemaUnits: SchemaUnits = pool.units()

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(30, Seconds), Span(100, Millis))

  private implicit val routeTimeout: RouteTestTimeout = RouteTestTimeout(60.seconds)

  private val Columns = 25000

  private lazy val repo = new DataSourceRepository(systemDb)

  private def user = AuthenticatedUser(UserId(userId))

  private def seedText(name: String, columns: Int): String = {
    val id = UUID.randomUUID().toString
    await(systemDb.withSystemContext(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
             VALUES ($id, $name, 'text', '{"path":"a.txt"}'::jsonb, $userId::uuid, now(), now(),
                     (SELECT jsonb_agg(jsonb_build_object('name', 'prev_' || i, 'type', 'integer') ORDER BY i) FROM generate_series(1, $columns) AS g(i)))"""
    ))
    id
  }

  private def source(id: String) = await(repo.findByIdOwned(DataSourceId(id), user)).get
  private def columns(id: String) = await(StoredColumns.of(repo, DataSourceId(id))(system.dispatcher))

  private def refresh(id: String): HttpRequest = Post(s"/api/data-sources/$id/refresh").addHeader(sessionCookie).addHeader(csrfHeader)
  private def edit(id: String, config: String): HttpRequest =
    Patch(s"/api/data-sources/$id", json(s"""{"config":$config}""")).addHeader(sessionCookie).addHeader(csrfHeader)

  private def answered(request: HttpRequest): (StatusCode, String) = request ~> routes ~> check((status, responseAs[String]))

  private def restored(): Unit = { eventually(pool.inUse shouldBe 0L); pool.limitTo(None); pool.resetPeak() }

  Seq(("an ordinary", 10), ("a wide", Columns)).foreach { case (label, width) =>
    s"a file refresh of $label source" should {
      "answer with the list from before it, byte for byte, and give any claim back" in {
        val id       = seedText(s"refresh-$width", width)
        val previous = columns(id)
        pool.resetPeak()
        val (status, body) = answered(refresh(id))
        withClue(body.take(300))(status shouldBe StatusCodes.OK)
        // Everything but the list is as the refresh found the row; the list is the previous one.
        val expected = dataSourceResponseFormat.write(DataSourceResponse.fromDomain(source(id), previous)).asJsObject
        body.parseJson.asJsObject.fields("inferredSchema") shouldBe expected.fields("inferredSchema")
        columns(id) should not be previous
        if (width == Columns) pool.peak should be > 0L else pool.peak shouldBe 0L
        restored()
      }
    }
  }

  "a file refresh of a wide source on a full pool" should {
    "be refused busy and write nothing" in {
      val id     = seedText("refresh-full", Columns)
      val before = source(id).updatedAt
      pool.limitTo(Some(0L))
      val (status, body) = answered(refresh(id))
      withClue(body.take(300))(status shouldBe StatusCodes.ServiceUnavailable)
      body should include(SourceReadLimits.SourceRowsBusyMessage)
      source(id).updatedAt shouldBe before
      restored()
    }
  }

  "a config edit that cannot change the list" should {
    "answer with it, and save nothing when it is refused" in {
      val wide = wideRest(Columns)
      val (status, body) = answered(edit(wide.id, """{"rowCap":111}"""))
      withClue(body.take(300))(status shouldBe StatusCodes.OK)
      val expected = dataSourceResponseFormat.write(DataSourceResponse.fromDomain(source(wide.id), columns(wide.id))).asJsObject
      body.parseJson.asJsObject.fields("source") shouldBe expected
      restored()

      val before = source(wide.id).updatedAt
      pool.limitTo(Some(0L))
      answered(edit(wide.id, """{"rowCap":222}"""))._1 shouldBe StatusCodes.ServiceUnavailable
      source(wide.id).updatedAt shouldBe before
      restored()
    }
  }

  "a saved config edit whose re-read failed" should {
    "answer with the previous list and the fetch error" in {
      val wide = wideRest(Columns)
      val (status, body) = answered(edit(wide.id, """{"endpoint":"/fail"}"""))
      withClue(body.take(300))(status shouldBe StatusCodes.OK)
      val fields = body.parseJson.asJsObject.fields
      fields should contain key "fetchError"
      fields("source").asJsObject.fields("inferredSchema").asInstanceOf[JsArray].elements should have size Columns.toLong
      restored()
    }

    "say that the edit was saved when the previous list cannot be held" in {
      val wide = wideRest(Columns)
      pool.limitTo(Some(0L))
      val (status, body) = answered(edit(wide.id, """{"endpoint":"/fail"}"""))
      withClue(body.take(300))(status shouldBe StatusCodes.ServiceUnavailable)
      body should include(SourceConfigEditService.SavedButListUnavailableMessage)
      source(wide.id).toString should include("/fail")
      restored()
    }

    "answer an ordinary source on a full pool all the same" in {
      val narrow = wideRest(10)
      pool.limitTo(Some(0L))
      val (status, body) = answered(edit(narrow.id, """{"endpoint":"/fail"}"""))
      withClue(body.take(300))(status shouldBe StatusCodes.OK)
      body.parseJson.asJsObject.fields("source").asJsObject.fields("inferredSchema").asInstanceOf[JsArray].elements should have size 10L
      restored()
    }
  }
}
