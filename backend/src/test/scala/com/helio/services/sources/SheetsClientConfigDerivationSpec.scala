package com.helio.services.sources

import com.helio.api.protocols.pipelines.PipelineProposal
import com.helio.api.JsonProtocols
import com.helio.api.protocols.sources.{CreateSourceRequest, PatchDataSourceRequest, RestApiConfigPayload}
import com.helio.domain.model._
import com.helio.services.ServiceError
import com.helio.services.auth.AuthRefusal
import com.helio.testsupport.TestSchemaUnits
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2227 2.2 / 2.3 / 2.4 / 2.8 (guards): the three client-config reads that carry a Sheets `connectorId` (POST /api/sources/infer, POST /api/sources/test,
 *  analyze-proposal's inline root) derive the request from `parameters` first, are refused (403 FEATURE_OFF, the stub receives nothing) while the flag is
 *  off, and fail closed with no connector repository wired. */
class SheetsClientConfigDerivationSpec extends AnyWordSpec with Matchers with SheetsDerivationFixture with JsonProtocols {

  private val Off = Left(ServiceError.AuthRefused(AuthRefusal.GoogleSheetsOff))

  private def payload(endpoint: String = "/spreadsheets/stale/values/X", params: Map[String, String] = sheetsParams("E5:F9")): RestApiConfigPayload =
    RestApiConfigPayload(connectorId = Some(sheetsConnector.id.value), endpoint = Some(endpoint), method = Some("GET"), parameters = Some(params))

  private def proposal(params: Map[String, String] = sheetsParams("E5:F9")): PipelineProposal = {
    val p = JsObject(params.map { case (k, v) => k -> JsString(v) })
    s"""{"pipelineName":"p","roots":[{"type":"rest_api","name":"s","config":{"connectorId":"${sheetsConnector.id.value}","endpoint":"/spreadsheets/stale/values/X","method":"GET","parameters":$p}}],"steps":[],"outputs":[]}"""
      .parseJson.convertTo[PipelineProposal]
  }

  private def received(): Vector[String] = seenPaths

  "POST /api/sources/infer with a Sheets connectorId" should {
    "request the path derived from the parameters, not the disagreeing endpoint" in {
      seen.clear()
      await(on.inferRest(payload(), owner)).isRight shouldBe true
      received().map(_.takeRight(6)) shouldBe Vector("!E5:F9")
    }
    "refuse an invalid parameter with a 400 naming it, reading nothing" in {
      seen.clear()
      val r = await(on.inferRest(payload(params = sheetsParams(id = "a/b")), owner))
      r.left.toOption.get.message should include("spreadsheetId")
      received() shouldBe empty
    }
    "answer 403 FEATURE_OFF while the flag is off, and the stub receives zero requests" in {
      seen.clear()
      await(off.inferRest(payload(), owner)) shouldBe Off
      received() shouldBe empty
    }
  }

  "POST /api/sources/test with a Sheets connectorId" should {
    "request the path derived from the parameters" in {
      seen.clear()
      await(on.testRest(payload(), owner)).toOption.get.ok shouldBe true
      received().map(_.takeRight(6)) shouldBe Vector("!E5:F9")
    }
    "refuse an invalid parameter with a 400 naming it" in {
      seen.clear()
      await(on.testRest(payload(params = sheetsParams(range = "")), owner)).left.toOption.get.message should include("range")
      received() shouldBe empty
    }
    "answer 403 FEATURE_OFF while the flag is off, and the stub receives zero requests" in {
      seen.clear()
      await(off.testRest(payload(), owner)) shouldBe Off
      received() shouldBe empty
    }
  }

  "analyze-proposal with an inline Sheets root" should {
    "request the path derived from the parameters" in {
      seen.clear()
      await(pipelineService.analyzeProposal(proposal(), owner, TestSchemaUnits.unit())).isRight shouldBe true
      received().map(_.takeRight(6)) shouldBe Vector("!E5:F9")
    }
    "refuse an invalid parameter with a 400 naming it" in {
      seen.clear()
      await(pipelineService.analyzeProposal(proposal(sheetsParams(id = "a/b")), owner, TestSchemaUnits.unit())).left.toOption.get.message should include("spreadsheetId")
      received() shouldBe empty
    }
    "answer 403 FEATURE_OFF while the flag is off, and the stub receives zero requests" in {
      seen.clear()
      await(pipelineServiceOff.analyzeProposal(proposal(), owner, TestSchemaUnits.unit())) shouldBe Off
      received() shouldBe empty
    }
  }

  "a service with no connector repository" should {
    val noRepo = () => new SourceService(dataSourceRepo, driver, connectorRepo = null)
    val curated = "REST sources require a Connector; the Connector service is unavailable"

    "answer the curated 400 for an edit of a connectorId source, writing nothing" in {
      val id     = createSheets().source.id
      val before = storedRest(id)
      val r      = await(noRepo().configEdit.patch(DataSourceId(id), PatchDataSourceRequest(None, Some("""{"rowCap":2000}""".parseJson.asJsObject)), owner))
      r shouldBe Left(ServiceError.BadRequest(curated))
      storedRest(id) shouldBe before
    }
    "answer the curated 400 for infer and test with a connectorId, reading nothing" in {
      seen.clear()
      await(noRepo().inferRest(payload(), owner)) shouldBe Left(ServiceError.BadRequest(curated))
      await(noRepo().testRest(payload(), owner)) shouldBe Left(ServiceError.BadRequest(curated))
      received() shouldBe empty
    }
  }

  "GUARDS (green today)" should {
    "GUARD: a Sheets tuning-only edit leaves the stored request byte-identical and makes no fetch" in {
      val id     = createSheets().source.id
      val before = storedRest(id).config
      seen.clear()
      await(on.configEdit.patch(DataSourceId(id), PatchDataSourceRequest(None, Some("""{"rowCap":2000}""".parseJson.asJsObject)), owner)).isRight shouldBe true
      storedRest(id).config shouldBe before.copy(rowCap = Some(2000))
      received() shouldBe empty
    }
    "GUARD: create stores the derived request, and the inline-root dry run reads the derived path" in {
      val created = createSheets("G1:H2")
      storedRest(created.source.id).config.endpoint shouldBe derivedEndpoint("G1:H2")
      seen.clear()
      val request = CreateSourceRequest("dry", DataSourceKind.RestApi, payload(), None)
      await(on.dryRunRestSchema(request, owner, () => Right(()))).isRight shouldBe true
      received().map(_.takeRight(6)) shouldBe Vector("!E5:F9")
    }
  }
}
