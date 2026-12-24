package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, DataSourceConfigCodec, PatchDataSourceRequest}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import com.helio.services.auth.AuthRefusal
import com.helio.testsupport.{FeatureFlagTestSupport, StoredColumns}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._

/** HEL-2227 2.1: a config edit of a Google Sheets source rebuilds the stored request from its `parameters` in the one derivation, refuses an edit of a
 *  derived key, repairs a disagreeing row, and is refused (403 FEATURE_OFF, nothing derived or written) while the flag is off. */
class SheetsConfigEditDerivationSpec extends AnyWordSpec with Matchers with SheetsDerivationFixture {

  private def patch(svc: SourceService, id: String, cfg: String): Either[ServiceError, CreateSourceResponse] =
    await(svc.configEdit.patch(DataSourceId(id), PatchDataSourceRequest(None, Some(cfg.parseJson.asJsObject)), owner))

  private def paramsJson(range: String, id: String = ValidId): String =
    s"""{"parameters":{"spreadsheetId":"$id","tab":"Tab","range":"$range"}}"""

  private def message(r: Either[ServiceError, _]): String = r.left.toOption.get.message

  "a config edit of a Sheets source" should {
    "store and request the endpoint derived from a changed range, and re-infer" in {
      val id = createSheets("A1:B3").source.id
      val r  = patch(on, id, paramsJson("C1:D9")).toOption.get
      r.fetchError shouldBe None
      r.inferredSchema.map(_.fields.map(_.name)) shouldBe Some(Vector("name", "qty"))
      storedRest(id).config.endpoint shouldBe derivedEndpoint("C1:D9")
      seenPaths.exists(_.endsWith("!C1:D9")) shouldBe true
    }

    "refuse an edited derived key naming it, and leave the row unchanged" in {
      val id     = createSheets().source.id
      val before = storedRest(id)
      Seq(
        "endpoint"     -> """{"endpoint":"/spreadsheets/other/values/X"}""",
        "method"       -> """{"method":"POST"}""",
        "queryParams"  -> """{"queryParams":{"a":"b"}}""",
        "rootSelector" -> """{"rootSelector":"rows"}"""
      ).foreach { case (key, cfg) =>
        val m = message(patch(on, id, cfg))
        m should include(key)
        m should include("derived from parameters")
        m should include("spreadsheetId, tab or range")
      }
      storedRest(id) shouldBe before
    }

    "repair a disagreeing stored row when parameters are patched with their stored value, re-infer and name endpoint in the audit" in {
      val audited = new SourceService(dataSourceRepo, driver, auditService = new AuditService(new AuditEventRepository(ctx)), connectorRepo = connectorRepo, featureGate = FeatureFlagTestSupport.sheetsOnGate)
      val id      = createSheets("A1:B3").source.id
      val stale   = storedRest(id).config.copy(endpoint = "/spreadsheets/stale/values/X")
      await(dataSourceRepo.updateConfigInternal(DataSourceId(id), DataSourceConfigCodec.encodeRest(stale)))
      val r = patch(audited, id, paramsJson("A1:B3")).toOption.get
      r.fetchError shouldBe None
      r.inferredSchema.isDefined shouldBe true
      storedRest(id).config.endpoint shouldBe derivedEndpoint("A1:B3")
      val keys = (1 to 50).iterator.map { _ =>
        Thread.sleep(100)
        await(new AuditEventRepository(ctx).findByActor(owner.id, owner.id)).filter(e => e.resourceId.contains(id) && e.action == "data_source.update")
      }.find(_.nonEmpty).map(_.head.metadata.asJsObject.fields("changedKeys").convertTo[Vector[String]])
      keys.getOrElse(Vector.empty) should contain("endpoint")
    }

    "refuse an invalid merged parameter naming it, and write nothing" in {
      val id     = createSheets().source.id
      val before = storedRest(id)
      message(patch(on, id, paramsJson("A1:B3", id = "a/b"))) should include("spreadsheetId")
      message(patch(on, id, """{"parameters":{"spreadsheetId":"x","tab":"","range":"A1"}}""")) should include("tab")
      storedRest(id) shouldBe before
    }

    "answer 403 FEATURE_OFF with the config, schema and updated_at unchanged while the flag is off" in {
      val id     = createSheets().source.id
      val before = await(dataSourceRepo.findByIdInternal(DataSourceId(id))).get
      seen.clear()
      patch(off, id, paramsJson("C1:D9")) shouldBe Left(ServiceError.AuthRefused(AuthRefusal.GoogleSheetsOff))
      patch(off, id, """{"rowCap":2000}""") shouldBe Left(ServiceError.AuthRefused(AuthRefusal.GoogleSheetsOff))
      val after = await(dataSourceRepo.findByIdInternal(DataSourceId(id))).get
      (after.asInstanceOf[RestSource].config, after.updatedAt) shouldBe ((before.asInstanceOf[RestSource].config, before.updatedAt))
      await(StoredColumns.of(dataSourceRepo, after.id)) should not be empty // the list the refused edit left in place
      seenPaths shouldBe empty
    }

    "answer 403 not 400 for invalid parameters while the flag is off (the derivation is not reached)" in {
      val id = createSheets().source.id
      patch(off, id, paramsJson("A1:B3", id = "a/b")) shouldBe Left(ServiceError.AuthRefused(AuthRefusal.GoogleSheetsOff))
    }

    "GUARD (green today): answer 400 for rowCap 25001 while the flag is off, because step-1 validation runs before the flag" in {
      val id = createSheets().source.id
      patch(off, id, """{"rowCap":25001}""").left.toOption.get shouldBe a[ServiceError.BadRequest]
    }
  }
}
