package com.helio.api.routes.panels

import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.JsonProtocols
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, StoredObjectDeletionRepository}
import com.helio.services.sources.StoredObjectDeletionService
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.testkit.HelioRouteTest
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._
import java.time.Instant
import java.util.UUID
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.DurationInt

/** HEL-1976: the file-field and counter-control submit tests (same subjects as the original [[FormSubmitRoutesSpec]]); shared setup in [[FormSubmitRoutesSupport]]. */
class FormSubmitRoutesFilesAndCounterSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with FormSubmitRoutesSupport {

  // HEL-1086 tasks.md 3.1/3.2: file-field coverage — a declared `photo` (`binary-ref`) field
  // alongside the shared `quantity`/`note`/`status` schema above.
  private val fileSchemaJson =
    """[{"name":"quantity","type":"integer","required":true},
      | {"name":"note","type":"string","required":false},
      | {"name":"photo","type":"binary-ref","required":false}]"""
      .stripMargin.replaceAll("\n", "")

  private val fileFieldsJson =
    """[{"sourceField":"quantity","control":"number","required":true},
      | {"sourceField":"note","control":"text"},
      | {"sourceField":"photo","control":"file"}]""".stripMargin

  private val requiredFileFieldsJson =
    """[{"sourceField":"quantity","control":"number","required":true},
      | {"sourceField":"note","control":"text"},
      | {"sourceField":"photo","control":"file","required":true}]""".stripMargin

  "POST /api/panels/:id/submit — file fields (HEL-1086)" should {
    "store an attached file on local backend and write a resolvable binary-ref cell" in {
      val before = writtenPaths.size
      val src = seedDataset(ownerId, "src-file-ok", schemaJson = fileSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(fileFieldsJson).replace("__DS__", src))

      submitMultipart(
        panelId,
        """{"quantity":3,"note":"hello"}""",
        Seq(("photo", "report.pdf", "file bytes".getBytes("UTF-8")))
      ) ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
      rowCount(src) shouldBe 1
      writtenPaths.size shouldBe (before + 1)
      writtenPaths.last should startWith("form-uploads/")
      writtenPaths.last should endWith(".pdf")

      val row = await(ctx.withSystemContext(
        sql"""SELECT data FROM dataset_rows WHERE data_source_id = $src""".as[String].head
      )).parseJson.convertTo[Vector[JsValue]]
      val photoCell = row(2).asJsObject
      photoCell.fields("storageKey") shouldBe JsString(writtenPaths.last)
      photoCell.fields("filename") shouldBe JsString("report.pdf")
    }

    // HEL-1434 probe: phase 1 passes, the files are stored, then the in-lock append is refused (here: the bound source
    // vanishes between the two). The append returned `Left`, no row exists, so the stored objects are unreferenced.
    "remove the stored objects when the in-lock append is refused after the files were written (HEL-1434)" in {
      val src = seedDataset(ownerId, "src-file-append-refused", schemaJson = fileSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(fileFieldsJson).replace("__DS__", src))
      val writtenBefore = writtenPaths.synchronized(writtenPaths.toList)
      afterWrite = () => { await(ctx.withSystemContext(sqlu"""DELETE FROM data_sources WHERE id = $src""")); () }
      try {
        submitMultipart(
          panelId,
          """{"quantity":3,"note":"hello"}""",
          Seq(("photo", "report.pdf", "file bytes".getBytes("UTF-8")))
        ) ~> routes ~> check {
          status shouldBe StatusCodes.NotFound
        }
      } finally afterWrite = () => ()
      val written = writtenPaths.synchronized(writtenPaths.toList).diff(writtenBefore)
      written should have size 1
      deletedPaths.synchronized(deletedPaths.toList) should contain(written.head)
    }

    // HEL-1434 safety property, completed by HEL-1530: a FAILED append future is ambiguous (the append may have
    // committed), so the stored objects are NOT removed at once. They are queued behind a grace window and the drain
    // deletes one only when no committed row holds its key. The wrong-shaped (but valid JSONB) declared schema makes
    // the in-lock append throw after phase 1 already read the real schema -- a rolled-back append, no row.
    "queue the stored objects behind a grace window when the in-lock append future fails, and remove them after it (HEL-1530)" in {
      val src = seedDataset(ownerId, "src-file-append-failed", schemaJson = fileSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(fileFieldsJson).replace("__DS__", src))
      val writtenBefore = writtenPaths.synchronized(writtenPaths.toList)
      afterWrite = () => {
        await(ctx.withSystemContext(sqlu"""UPDATE data_sources SET dataset_schema = '{"x":1}'::jsonb WHERE id = $src"""))
        ()
      }
      try {
        submitMultipart(
          panelId,
          """{"quantity":3,"note":"hello"}""",
          Seq(("photo", "report.pdf", "file bytes".getBytes("UTF-8")))
        ) ~> routes ~> check {
          status.isSuccess() shouldBe false
        }
      } finally afterWrite = () => ()
      val written = writtenPaths.synchronized(writtenPaths.toList).diff(writtenBefore)
      written should have size 1
      val key = written.head
      key should startWith("form-uploads/")
      deletedPaths.synchronized(deletedPaths.toList) should not contain key
      await(ctx.withSystemContext(
        sql"""SELECT count(*) FROM dataset_rows WHERE data_source_id = $src""".as[Int].head
      )) shouldBe 0
      // queued as a new-style row held back by the grace window (900 s)
      val queued = await(ctx.withSystemContext(
        sql"""SELECT source_table, claimed_at = 'infinity', EXTRACT(EPOCH FROM (not_before - now()))
              FROM stored_object_deletions WHERE storage_key = $key""".as[(String, Boolean, Double)]
      ))
      queued should have size 1
      queued.head._1 shouldBe "form_submit_failed"
      queued.head._2 shouldBe true
      queued.head._3 should (be > 800.0 and be <= 900.0)
      // inside the grace window the drain leaves it; after it, no committed row holds the key, so it is removed
      val drain = new StoredObjectDeletionService(new StoredObjectDeletionRepository(ctx)(routeEc), stubFileSystem, graceClock(0))(routeEc)
      await(drain.runPass())
      deletedPaths.synchronized(deletedPaths.toList) should not contain key
      val later = new StoredObjectDeletionService(new StoredObjectDeletionRepository(ctx)(routeEc), stubFileSystem, graceClock(1000))(routeEc)
      await(later.runPass())
      deletedPaths.synchronized(deletedPaths.toList) should contain(key)
    }

    "never let the submitted filename become the storage key (path-traversal safe)" in {
      val src = seedDataset(ownerId, "src-file-traversal", schemaJson = fileSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(fileFieldsJson).replace("__DS__", src))

      submitMultipart(
        panelId,
        """{"quantity":3,"note":"hello"}""",
        Seq(("photo", "../../etc/passwd.txt", "x".getBytes("UTF-8")))
      ) ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
      val row = await(ctx.withSystemContext(
        sql"""SELECT data FROM dataset_rows WHERE data_source_id = $src""".as[String].head
      )).parseJson.convertTo[Vector[JsValue]]
      val storageKey = row(2).asJsObject.fields("storageKey").convertTo[String]
      storageKey should startWith("form-uploads/")
      storageKey should not include ".."
      storageKey should not include "/etc/"
    }

    "reject a required file field with no attached file, writing nothing" in {
      val before = writtenPaths.size
      val src = seedDataset(ownerId, "src-file-required", schemaJson = fileSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(requiredFileFieldsJson).replace("__DS__", src))

      submit(panelId, """{"values":{"quantity":3,"note":"hello"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val fieldErrors = responseAs[String].parseJson.asJsObject.fields("fieldErrors").convertTo[Vector[JsValue]].map(_.asJsObject)
        fieldErrors.exists(e => e.fields("field") == JsString("photo") && e.fields("reason") == JsString("required")) shouldBe true
      }
      rowCount(src) shouldBe 0
      writtenPaths.size shouldBe before
    }

    "reject a disallowed file extension, writing nothing" in {
      val before = writtenPaths.size
      val src = seedDataset(ownerId, "src-file-badext", schemaJson = fileSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(fileFieldsJson).replace("__DS__", src))

      submitMultipart(
        panelId,
        """{"quantity":3,"note":"hello"}""",
        Seq(("photo", "payload.exe", "x".getBytes("UTF-8")))
      ) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val fieldErrors = responseAs[String].parseJson.asJsObject.fields("fieldErrors").convertTo[Vector[JsValue]].map(_.asJsObject)
        fieldErrors.exists(e => e.fields("field") == JsString("photo") && e.fields("reason") == JsString("invalid")) shouldBe true
      }
      rowCount(src) shouldBe 0
      writtenPaths.size shouldBe before
    }

    "reject an oversized file, writing nothing" in {
      val before = writtenPaths.size
      val src = seedDataset(ownerId, "src-file-toobig", schemaJson = fileSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(fileFieldsJson).replace("__DS__", src))
      val oversized = new Array[Byte](10485760 + 1)

      submitMultipart(
        panelId,
        """{"quantity":3,"note":"hello"}""",
        Seq(("photo", "report.pdf", oversized))
      ) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val fieldErrors = responseAs[String].parseJson.asJsObject.fields("fieldErrors").convertTo[Vector[JsValue]].map(_.asJsObject)
        fieldErrors.exists(e => e.fields("field") == JsString("photo") && e.fields("reason") == JsString("invalid")) shouldBe true
      }
      rowCount(src) shouldBe 0
      writtenPaths.size shouldBe before
    }

    // C3/design.md "A rejected submit stores no file": the file itself is valid, but a SIBLING
    // field (the form-tightened-required `note`, missing here) fails — no file write must happen.
    "never write a valid attached file when a sibling field fails (C3)" in {
      val before = writtenPaths.size
      val src = seedDataset(ownerId, "src-file-sibling-fails", schemaJson = fileSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val requiredNoteFields =
        """[{"sourceField":"quantity","control":"number","required":true},
          | {"sourceField":"note","control":"text","required":true},
          | {"sourceField":"photo","control":"file"}]""".stripMargin
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(requiredNoteFields).replace("__DS__", src))

      submitMultipart(
        panelId,
        """{"quantity":3}""",
        Seq(("photo", "report.pdf", "file bytes".getBytes("UTF-8")))
      ) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val fieldErrors = responseAs[String].parseJson.asJsObject.fields("fieldErrors").convertTo[Vector[JsValue]].map(_.asJsObject)
        fieldErrors.exists(e => e.fields("field") == JsString("note") && e.fields("reason") == JsString("required")) shouldBe true
      }
      rowCount(src) shouldBe 0
      writtenPaths.size shouldBe before
    }

    "leave an optional file field unsupplied without error" in {
      val src = seedDataset(ownerId, "src-file-optional-empty", schemaJson = fileSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(fileFieldsJson).replace("__DS__", src))

      submit(panelId, """{"values":{"quantity":3,"note":"hello"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
      rowCount(src) shouldBe 1
    }
  }

  // HEL-1089 tasks.md 2.6: no counter UI chrome exists yet (HEL-1088) — this exercises the
  // `counter`-control submit path end-to-end through the real HTTP route, the only feasible
  // "e2e" coverage available at this ticket's scope. `FormSchemaConsistencySpec`/
  // `FormSubmissionSpec` already cover the domain-layer rules exhaustively; this confirms the
  // whole stack (route -> PanelService -> DataSourceService -> DataSourceRepository) wires
  // together for a real request.
  private val counterSchemaJson =
    """[{"name":"delta","type":"integer","required":true},
      | {"name":"occurred_at","type":"timestamp","required":true},
      | {"name":"value","type":"integer","required":false}]"""
      .stripMargin.replaceAll("\n", "")

  private def counterFormConfig: String =
    formConfig("""[{"sourceField":"delta","control":"counter"}]""")

  "POST /api/panels/:id/submit — counter control (HEL-1089)" should {
    "append a row with a server-assigned occurred_at, ignoring a client-supplied one" in {
      val src = seedDataset(ownerId, "src-counter-occurred-at", schemaJson = counterSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, counterFormConfig.replace("__DS__", src))

      submit(panelId, """{"values":{"delta":1,"occurred_at":"1999-01-01T00:00:00Z"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
      val row = await(ctx.withSystemContext(
        sql"""SELECT data FROM dataset_rows WHERE data_source_id = $src""".as[String].head
      )).parseJson.convertTo[Vector[JsValue]]
      row.head shouldBe JsNumber(1)
      val storedOccurredAt = row(1).asInstanceOf[JsString].value
      storedOccurredAt should not be "1999-01-01T00:00:00Z"
      Instant.parse(storedOccurredAt).isAfter(Instant.parse("2020-01-01T00:00:00Z")) shouldBe true
      row(2) shouldBe JsNull
    }

    "pass through a client-supplied value as an inert snapshot" in {
      val src = seedDataset(ownerId, "src-counter-value-passthrough", schemaJson = counterSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, counterFormConfig.replace("__DS__", src))

      submit(panelId, """{"values":{"delta":-1,"value":41}}""") ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
      val row = await(ctx.withSystemContext(
        sql"""SELECT data FROM dataset_rows WHERE data_source_id = $src""".as[String].head
      )).parseJson.convertTo[Vector[JsValue]]
      row(2) shouldBe JsNumber(41)
    }

    "reject a non-numeric delta with a structured fieldError and write nothing" in {
      val src = seedDataset(ownerId, "src-counter-bad-delta", schemaJson = counterSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, counterFormConfig.replace("__DS__", src))

      submit(panelId, """{"values":{"delta":"nope"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val fieldErrors = responseAs[String].parseJson.asJsObject.fields("fieldErrors").convertTo[Vector[JsValue]].map(_.asJsObject)
        fieldErrors.exists(e => e.fields("field") == JsString("delta") && e.fields("reason") == JsString("number is required")) shouldBe true
      }
      rowCount(src) shouldBe 0
    }

    "accept a zero delta — zero is a legal event" in {
      val src = seedDataset(ownerId, "src-counter-zero", schemaJson = counterSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, counterFormConfig.replace("__DS__", src))

      submit(panelId, """{"values":{"delta":0}}""") ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
      rowCount(src) shouldBe 1
    }

    "produce one row per submission across a mixed +/- sequence, never mutating earlier rows" in {
      val src = seedDataset(ownerId, "src-counter-sequence", schemaJson = counterSchemaJson)
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, counterFormConfig.replace("__DS__", src))

      val deltas = Seq(1, 1, -1, 1, -1)
      deltas.foreach { d =>
        submit(panelId, s"""{"values":{"delta":$d}}""") ~> routes ~> check {
          status shouldBe StatusCodes.Created
        }
      }
      rowCount(src) shouldBe deltas.size

      val rowsBefore = await(ctx.withSystemContext(
        sql"""SELECT id, data FROM dataset_rows WHERE data_source_id = $src ORDER BY seq""".as[(String, String)]
      ))
      submit(panelId, """{"values":{"delta":1}}""") ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
      val rowsAfter = await(ctx.withSystemContext(
        sql"""SELECT id, data FROM dataset_rows WHERE data_source_id = $src ORDER BY seq""".as[(String, String)]
      ))
      rowsAfter.size shouldBe rowsBefore.size + 1
      // Every earlier row's id AND byte-for-byte `data` payload is untouched — the new
      // submission is a pure INSERT, never a read-modify-write of an existing row.
      rowsBefore.zip(rowsAfter.take(rowsBefore.size)).foreach { case ((idBefore, dataBefore), (idAfter, dataAfter)) =>
        idAfter shouldBe idBefore
        dataAfter shouldBe dataBefore
      }
    }

    "reject binding a counter field to a dataset missing occurred_at/value at config time" in {
      val src = seedDataset(ownerId, "src-counter-bad-schema",
        schemaJson = """[{"name":"delta","type":"integer","required":true}]""")
      val dashboardId = seedDashboard(ownerId)

      Post(
        "/api/panels",
        json(s"""{"dashboardId":"$dashboardId","title":"Counter","type":"form",
                 |"config":${counterFormConfig.replace("__DS__", src)}}""".stripMargin)
      ).addHeader(sessionCookie(ownerToken)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }
}
