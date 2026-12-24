package com.helio.services.sources

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.StoredColumns
import com.helio.services.ServiceError
import com.helio.services.sources.DataSourceService
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.server.Directives._
import com.helio.api.protocols.sources.{FieldOverridePayload, StaticColumnPayload, StaticDataPayload, StaticDataSourceRequest}
import com.helio.domain.model._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json.{JsArray, JsNull, JsNumber, JsString, JsValue}
import java.nio.charset.StandardCharsets
import java.time.Instant

/** Service-level coverage for `DataSourceService`, focused on the cycle-2
 *  Fix D refresh-upsert behaviour: refresh against a CSV / Static source
 *  whose linked DataType is missing must re-create the DT (instead of the
 *  pre-fix silent no-op), and a CSV refresh against a missing file must
 *  surface an actionable BadRequest. */
class DataSourceServiceSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with BeforeAndAfterAll with TempDirectorySupport with DataSourceServiceSupport {

  "DataSourceService.refresh (CSV)" should {

    "update the source's inferredSchema when already populated" in {
      cleanDb()
      val src = createCsvSource("a,b\n1,2\n3,4")

      val result = await(service.refresh(src.id, None, user))

      result.isRight shouldBe true
      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
      schema.map(_.name) should contain allOf ("a", "b")
    }

    // HEL-1424: refresh re-infers nullability from the new file and persists it for CSV.
    "persist the refreshed nullability (a column that gained a blank becomes nullable)" in {
      cleanDb()
      val src = createCsvSource("id,score\n1,5\n2,6\n")
      await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher)).map(f => f.name -> f.nullable) shouldBe
        Vector("id" -> Some(false), "score" -> Some(false))
      src match {
        case c: CsvSource => await(fileSystem.write(c.config.path, "id,score\n1,5\n2,\n".getBytes(StandardCharsets.UTF_8)))
        case other        => fail(s"expected CsvSource, got $other")
      }

      await(service.refresh(src.id, None, user)).isRight shouldBe true

      await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher)).map(f => f.name -> f.nullable) shouldBe
        Vector("id" -> Some(false), "score" -> Some(true))
    }

    // HEL-904: there's no separate DataType row to orphan anymore — inferredSchema is a plain
    // column on the source — so "Fix D" is now just "refresh re-populates it from empty".
    "re-populate the source's inferredSchema when it was empty (Fix D)" in {
      cleanDb()
      val src = createCsvSource("col1,col2\n1,2")
      await(dataSourceRepo.upsertInferredSchema(src.id, Vector.empty, Instant.now(), user))
      await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher)) shouldBe empty

      val result = await(service.refresh(src.id, None, user))

      result.isRight shouldBe true
      val recreated = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
      recreated.map(_.name) should contain allOf ("col1", "col2")
    }

    "return BadRequest with an actionable message when the source file is missing" in {
      cleanDb()
      val src = createCsvSource("x\n1")
      // Wipe the underlying file so the refresh read fails with NoSuchFileException.
      src match {
        case c: CsvSource => await(fileSystem.delete(c.config.path))
        case _ => fail("expected CsvSource")
      }

      val result = await(service.refresh(src.id, None, user))

      result match {
        case Left(ServiceError.BadRequest(msg)) =>
          msg should include("missing on disk")
          msg should include("re-upload")
        case other => fail(s"Expected BadRequest, got: $other")
      }
    }
  }

  // HEL-893 design D3/tasks.md 3.1/3.2: the ONE real CSV override-application site
  // (DataSourceService.createCsv's inline override block) rejects any override whose type isn't
  // "string" -- a CSV cell materializes as String, always, so any other override would re-create
  // the declared-vs-runtime defect this change removes.
  "DataSourceService.createCsv — field-type override constraint (HEL-893)" should {
    "reject a non-string CSV field-type override, naming the cast step, and create no source" in {
      cleanDb()
      val bytes = "id,count\n1,10\n2,20".getBytes(StandardCharsets.UTF_8)
      val overrides = Vector(FieldOverridePayload("count", "Count", "integer"))

      val result = await(service.createCsv("Counts", bytes, overrides, user))

      result match {
        case Left(ServiceError.BadRequest(msg)) =>
          msg should include("count")
          msg should include("cast")
        case other => fail(s"Expected BadRequest, got: $other")
      }
      await(dataSourceRepo.findAll(user.id, Page(0, 50), None)).items.map(_.name) should not contain "Counts"
    }

    "accept a string CSV field-type override" in {
      cleanDb()
      val bytes = "id,count\n1,10\n2,20".getBytes(StandardCharsets.UTF_8)
      val overrides = Vector(FieldOverridePayload("count", "Count", "string"))

      val src = await(service.createCsv("Counts", bytes, overrides, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createCsv failed: $e")
      }
      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
      schema.find(_.name == "count").map(_.`type`) shouldBe Some("string")
    }

    "accept a displayName-only override alongside a string dataType" in {
      cleanDb()
      val bytes = "id,count\n1,10\n2,20".getBytes(StandardCharsets.UTF_8)
      val overrides = Vector(FieldOverridePayload("count", "Total Count", "string"))

      val src = await(service.createCsv("Counts", bytes, overrides, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createCsv failed: $e")
      }
      // displayName isn't projected onto SchemaField (design.md: SchemaInferenceFacade.
      // toSchemaFields drops it) -- this asserts the override still applies without erroring,
      // which is the behavior this test protects.
      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
      schema.find(_.name == "count").map(_.`type`) shouldBe Some("string")
    }
  }

  "DataSourceService.createStatic" should {
    // HEL-893 design D2: the legacy-synonym canonicalization this test pins (double/long/date ->
    // float/integer/timestamp) still runs -- it's the FALLBACK path for a column with no stored
    // rows. With rows present, the registered type now derives from what the cells actually
    // materialize (`PipelineRowJson.staticColumnRuntimeType`): every JsNumber cell -> "float"
    // (not "integer", even for a whole number), and the JsString "2026-01-01" cell -> "string"
    // (not "timestamp" -- the declared type is never consulted when rows are present).
    "canonicalize a non-canonical legacy column type (double/long/date) before persisting inferredSchema (HEL-906 cycle 4)" in {
      cleanDb()
      val createReq = StaticDataSourceRequest(
        name    = "Legacy Types",
        `type`  = "static",
        columns = Vector(
          StaticColumnPayload("amount", "double"),
          StaticColumnPayload("count", "long"),
          StaticColumnPayload("createdAt", "date")
        ),
        rows = Vector(Vector(JsNumber(1.5), JsNumber(3), JsString("2026-01-01")))
      )
      val src = await(service.createStatic(createReq, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createStatic failed: $e")
      }
      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
      schema.find(_.name == "amount").map(_.`type`) shouldBe Some("float")
      schema.find(_.name == "count").map(_.`type`) shouldBe Some("float")
      schema.find(_.name == "createdAt").map(_.`type`) shouldBe Some("string")
    }

    // HEL-893 design D2's "column with no rows falls back to the declared type, canonicalized"
    // scenario -- this is the case the test above's legacy-synonym canonicalization still covers.
    "falls back to the canonicalized declared type when a column has no rows" in {
      cleanDb()
      val createReq = StaticDataSourceRequest(
        name    = "No Rows",
        `type`  = "static",
        columns = Vector(
          StaticColumnPayload("amount", "double"),
          StaticColumnPayload("count", "long"),
          StaticColumnPayload("createdAt", "date")
        ),
        rows = Vector.empty
      )
      val src = await(service.createStatic(createReq, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createStatic failed: $e")
      }
      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
      schema.find(_.name == "amount").map(_.`type`) shouldBe Some("float")
      schema.find(_.name == "count").map(_.`type`) shouldBe Some("integer")
      schema.find(_.name == "createdAt").map(_.`type`) shouldBe Some("timestamp")
    }

    "reject an entirely unrecognized column type with a 400 naming every valid type (HEL-906 cycle 5, AC-3 boundary validation)" in {
      cleanDb()
      val createReq = StaticDataSourceRequest(
        name    = "Bad Types",
        `type`  = "static",
        columns = Vector(StaticColumnPayload("amount", "banana")),
        rows    = Vector(Vector(JsString("x")))
      )
      val result = await(service.createStatic(createReq, user))
      result match {
        case Left(ServiceError.BadRequest(msg)) =>
          msg should include("amount")
          msg should include("banana")
          msg should include("string")
          msg should include("integer")
        case other => fail(s"Expected BadRequest, got: $other")
      }
      // Nothing persisted -- confirms the validation genuinely runs BEFORE any write.
      await(dataSourceRepo.findAll(owner, Page(0, 100))).items.map(_.name) should not contain "Bad Types"
    }

    // HEL-1076 design.md Decision 3/7 + tasks.md 3.2/3.5: DatasetRowValidator gates acceptance --
    // a wrong-typed value is rejected, not coerced, and NOTHING is persisted for that write.
    "reject a write with a wrong-typed value via DatasetRowValidator, persisting no source" in {
      cleanDb()
      val createReq = StaticDataSourceRequest(
        name    = "Wrong Type",
        `type`  = "static",
        columns = Vector(StaticColumnPayload("age", "integer")),
        rows    = Vector(Vector(JsString("12")))
      )
      val result = await(service.createStatic(createReq, user))
      result match {
        case Left(ServiceError.BadRequest(msg)) =>
          msg shouldBe "row 0: field 'age' — expected integer, got string"
        case other => fail(s"Expected BadRequest, got: $other")
      }
      await(dataSourceRepo.findAll(owner, Page(0, 100))).items.map(_.name) should not contain "Wrong Type"
    }

    "reject a write missing a required field with no default" in {
      cleanDb()
      val createReq = StaticDataSourceRequest(
        name    = "Missing Required",
        `type`  = "static",
        columns = Vector(StaticColumnPayload("age", "integer", required = Some(true))),
        rows    = Vector(Vector(JsNull))
      )
      val result = await(service.createStatic(createReq, user))
      result match {
        case Left(ServiceError.BadRequest(msg)) => msg shouldBe "row 0: field 'age' is required"
        case other => fail(s"Expected BadRequest, got: $other")
      }
      await(dataSourceRepo.findAll(owner, Page(0, 100))).items.map(_.name) should not contain "Missing Required"
    }

    // skeptic-final-1.md CR3: the original version of this test only asserted `result.isRight` —
    // mutating both write paths to persist the RAW (un-filled) rows instead of the validator's
    // `validatedRows` left the whole suite green. Read back the actual persisted row so a
    // regression that drops the default-fill before persistence goes red here.
    "fill a missing required field from its declared default rather than reject, and persist the filled value" in {
      cleanDb()
      val createReq = StaticDataSourceRequest(
        name    = "Default Filled",
        `type`  = "static",
        columns = Vector(StaticColumnPayload("age", "integer", required = Some(true), default = Some(JsNumber(0)))),
        rows    = Vector(Vector(JsNull))
      )
      val src = await(service.createStatic(createReq, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createStatic failed: $e")
      }
      val readBack = await(dataSourceRepo.readDatasetRows(src.id)).get
      readBack.fields("rows") shouldBe JsArray(JsArray(Vector(JsNumber(0))))
    }

    // skeptic-final-1.md CR3 (refresh side): same default-fill persistence guard, on the
    // applyStaticRefresh path.
    "fill a missing required field from its declared default on refresh, and persist the filled value" in {
      cleanDb()
      val createReq = StaticDataSourceRequest(
        name    = "Default Filled Refresh",
        `type`  = "static",
        columns = Vector(StaticColumnPayload("age", "integer")),
        rows    = Vector(Vector(JsNumber(30)))
      )
      val src = await(service.createStatic(createReq, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createStatic failed: $e")
      }
      val refreshPayload = StaticDataPayload(
        columns = Vector(StaticColumnPayload("age", "integer", required = Some(true), default = Some(JsNumber(0)))),
        rows    = Vector(Vector[JsValue](JsNull))
      )
      val result = await(service.refresh(src.id, Some(refreshPayload), user))
      result.isRight shouldBe true
      val readBack = await(dataSourceRepo.readDatasetRows(src.id)).get
      readBack.fields("rows") shouldBe JsArray(JsArray(Vector(JsNumber(0))))
    }

    "reject a schema declaration whose default doesn't itself satisfy its declared type" in {
      cleanDb()
      val createReq = StaticDataSourceRequest(
        name    = "Bad Default",
        `type`  = "static",
        columns = Vector(StaticColumnPayload("age", "integer", default = Some(JsString("not-a-number")))),
        rows    = Vector.empty
      )
      val result = await(service.createStatic(createReq, user))
      result match {
        case Left(ServiceError.BadRequest(msg)) =>
          msg shouldBe "field 'age' — default expected integer, got string"
        case other => fail(s"Expected BadRequest, got: $other")
      }
    }

    // skeptic-final-1.md CR5: the codec-level test named for this ("canonicalize a non-canonical
    // 'double' type to 'float' on write") never actually passed the string `"double"` through
    // anywhere -- it constructed `DataFieldType.FloatType` directly. Exercise the real spec.md
    // scenario end-to-end: declare a field with the WIRE string `"double"` and assert the
    // PERSISTED declaration (`dataset_schema`, not `inferredSchema`) stores canonical `"float"`.
    "persists a caller-declared 'double' field's declaration as canonical 'float'" in {
      cleanDb()
      val createReq = StaticDataSourceRequest(
        name    = "Double Declared",
        `type`  = "static",
        columns = Vector(StaticColumnPayload("amount", "double")),
        rows    = Vector(Vector(JsNumber(1.5)))
      )
      val src = await(service.createStatic(createReq, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createStatic failed: $e")
      }
      val readBack = await(dataSourceRepo.readDatasetRows(src.id)).get
      val columns  = readBack.fields("columns").asInstanceOf[JsArray].elements
      val amountType = columns.map(_.asJsObject).find(_.fields("name") == JsString("amount")).get.fields("type")
      amountType shouldBe JsString("float")
    }
  }
}
