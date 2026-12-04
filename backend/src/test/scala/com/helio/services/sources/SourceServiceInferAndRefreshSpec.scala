package com.helio.services.sources

import com.helio.services.ServiceError
import com.helio.api.protocols.sources.{CreateSourceRequest, SqlCreateSourceRequest, SqlInferRequest}
import com.helio.services.sources.SourceService
import org.apache.pekko.actor.typed.scaladsl.adapter._
import com.helio.domain.model._
import com.helio.testkit.HelioRouteTest
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-1975: the infer, refresh and preview tests of [[SourceServiceSpec]]; same subjects, shared setup in [[SourceServiceSupport]]. */
class SourceServiceInferAndRefreshSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with SourceServiceSupport {


  "SourceService.inferSql" should {

    "return the inferred schema for a successful query" in {
      val svc     = service(restConnector(Right(JsArray())))
      val request = SqlInferRequest(DataSourceKind.Sql, sqlConfig("SELECT 1 AS one, 'x' AS label"))

      val schema = await(svc.inferSql(request)).getOrElse(fail("expected Right"))
      schema.fields.map(_.name) should contain theSameElementsAs Seq("one", "label")
    }

    "return a BadGateway ServiceError when the query fails" in {
      val svc     = service(restConnector(Right(JsArray())))
      val request = SqlInferRequest(DataSourceKind.Sql, sqlConfig("SELECT * FROM definitely_not_a_real_table"))

      val result = await(svc.inferSql(request))
      result.isLeft shouldBe true
      result.left.getOrElse(fail("expected Left")) shouldBe a[ServiceError.BadGateway]
    }
  }

  "SourceService.inferRest" should {

    "return the inferred schema for a successful fetch" in {
      val json: JsValue = JsObject("id" -> JsNumber(1), "active" -> JsBoolean(true))
      val svc            = service(restConnector(Right(json)))

      val schema = await(svc.inferRest(restConfigPayload, user)).getOrElse(fail("expected Right"))
      schema.fields.map(_.name) should contain theSameElementsAs Seq("id", "active")
    }

    "return a BadGateway ServiceError carrying the connector's error message when the fetch fails" in {
      val svc    = service(restConnector(Left("Request failed")))
      val result = await(svc.inferRest(restConfigPayload, user))
      result shouldBe Left(ServiceError.BadGateway("Request failed"))
    }
  }


  // HEL-904: refresh now re-writes `data_sources.inferred_schema` directly — there is no
  // companion DataType row and no version concept to bump; refresh is a plain in-place upsert.
  "SourceService.refresh (SQL)" should {

    "re-infer the schema onto the source's inferredSchema column" in {
      cleanDb()
      val svc     = service(restConnector(Right(JsArray())))
      val request = SqlCreateSourceRequest("RefreshMe", DataSourceKind.Sql, sqlConfig("SELECT 1 AS one"))
      val created = await(svc.createSql(request, user)) match {
        case Right(r) => r
        case Left(e)  => fail(s"createSql failed: $e")
      }
      val sourceId = DataSourceId(created.source.id)

      val refreshed = await(svc.refresh(sourceId, user)) match {
        case Right(ds) => ds
        case Left(e)   => fail(s"refresh failed: $e")
      }
      refreshed.inferredSchema.map(_.name) shouldBe Seq("one")
    }
  }

  "SourceService.refresh (REST)" should {

    "re-infer the schema onto the source's inferredSchema column" in {
      cleanDb()
      val json: JsValue = JsArray(JsObject("id" -> JsNumber(1)))
      val svc            = service(restConnector(Right(json)))
      val request        = CreateSourceRequest("RefreshRest", DataSourceKind.RestApi, restConfigPayload, None)
      val created = await(svc.createRest(request, user)) match {
        case Right(r) => r
        case Left(e)  => fail(s"createRest failed: $e")
      }
      val sourceId = DataSourceId(created.source.id)

      val refreshed = await(svc.refresh(sourceId, user)) match {
        case Right(ds) => ds
        case Left(e)   => fail(s"refresh failed: $e")
      }
      refreshed.inferredSchema.map(_.name) shouldBe Seq("id")
    }
  }

  // ── HEL-599 design.md D6 / task 5.9: previewRest agrees with the advertised schema + rows ──

  "SourceService.preview (REST)" should {

    "returns flat dotted keys for a nested response, matching the advertised schema" in {
      cleanDb()
      val json: JsValue = JsArray(
        JsObject("player_id" -> JsString("8800"), "stats" -> JsObject("pts_ppr" -> JsNumber(33.7)))
      )
      val svc     = service(restConnector(Right(json)))
      val created = await(svc.createRest(CreateSourceRequest("PreviewNested", DataSourceKind.RestApi, restConfigPayload, None), user)) match {
        case Right(r) => r
        case Left(e)  => fail(s"createRest failed: $e")
      }
      val schema = created.inferredSchema.getOrElse(fail("expected an inferred schema")).fields
      schema.map(_.name) should contain("stats.pts_ppr")

      val previewed = await(svc.preview(DataSourceId(created.source.id), user)) match {
        case Right(r) => r
        case Left(e)  => fail(s"preview failed: $e")
      }
      previewed.rows should have size 1
      val row = previewed.rows.head.asInstanceOf[JsObject]
      row.fields should contain key "stats.pts_ppr"
      row.fields should not contain key("stats")
    }

    "surfaces a broken rootSelector as BadGateway, not a 200 with zero rows" in {
      cleanDb()
      val json: JsValue = JsObject("data" -> JsArray(JsObject("id" -> JsNumber(1))))
      val svc     = service(restConnector(Right(json)))
      val payload = restConfigPayload.copy(rootSelector = Some("nope"))
      val created = await(svc.createRest(CreateSourceRequest("PreviewBadSelector", DataSourceKind.RestApi, payload, None), user)) match {
        case Right(r) => r
        case Left(e)  => fail(s"createRest failed: $e")
      }

      val result = await(svc.preview(DataSourceId(created.source.id), user))
      result.isLeft shouldBe true
      result.left.getOrElse(fail("expected Left")) shouldBe a[ServiceError.BadGateway]
    }

    // HEL-1015 design.md D6 ("preview is the trap"): previewRest MUST classify map-vs-struct
    // over the FULL fetched batch, then take(10) for display -- never the reverse. This fixture
    // is deliberately SYNTHETIC (not one of the committed real Sleeper payloads): it needs the
    // first 10 rows to classify DIFFERENTLY from the full batch, a shape none of the real staged
    // fixtures happen to contain, and hand-crafting it is the only way to pin the exact seam D6
    // warns about. Rows 0-9 all carry "m": {"shared": i} -- one key, always the same name, so
    // over JUST those 10 rows: union={shared}, coverage=1.0, intersection={shared} -> STRUCT.
    // Rows 10-14 each carry "m": {"other<i>": i} -- a distinct, never-repeated key. Over the
    // FULL 15 rows: union={shared,other10..other14} (6 keys), coverage=mean(1/6)=0.167<0.25,
    // intersection=empty (no key survives past row 9) -> MAP. A previewRest that classified over
    // jsRows.take(10) would (wrongly) flatten "m" as a struct (emitting "m.shared"); classifying
    // over the full batch first (correct, D6) flattens "m" as one bounded leaf, agreeing with
    // the schema SchemaInferenceEngine infers over the same full batch.
    "classifies over the FULL fetched batch, not the displayed take(10) (D6 ordering, real seam)" in {
      cleanDb()
      val rows: Vector[JsValue] =
        (0 until 10).map(i => JsObject("m" -> JsObject("shared" -> JsNumber(i)))).toVector ++
          (10 until 15).map(i => JsObject("m" -> JsObject(s"other$i" -> JsNumber(i)))).toVector
      val json: JsValue = JsArray(rows)
      val svc     = service(restConnector(Right(json)))
      val created = await(svc.createRest(CreateSourceRequest("PreviewD6Ordering", DataSourceKind.RestApi, restConfigPayload, None), user)) match {
        case Right(r) => r
        case Left(e)  => fail(s"createRest failed: $e")
      }
      val schemaFieldNames = created.inferredSchema.getOrElse(fail("expected an inferred schema")).fields.map(_.name).toSet
      // The schema, inferred over the full 15-row batch, must classify "m" as MAP -- exactly one
      // bounded "m" column, never "m.shared".
      schemaFieldNames shouldBe Set("m")

      val previewed = await(svc.preview(DataSourceId(created.source.id), user)) match {
        case Right(r) => r
        case Left(e)  => fail(s"preview failed: $e")
      }
      val previewKeySets = previewed.rows.map(_.asInstanceOf[JsObject].fields.keySet).toSet
      // Every displayed (first-10) preview row must agree with the schema's classification --
      // "m" only, never "m.shared" -- which is only true if preview classified over the FULL
      // batch before slicing to the first 10 for display.
      previewKeySets shouldBe Set(Set("m"))
    }
  }
}
