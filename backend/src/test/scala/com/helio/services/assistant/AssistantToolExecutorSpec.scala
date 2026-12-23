package com.helio.services.assistant

import com.helio.services.assistant.AssistantToolExecutor
import com.helio.services.panels.PanelCapabilityService
import com.helio.services.patchsets.PatchSetPreviewService
import com.helio.services.sources.SourceService
import com.helio.services.workspace.WorkspaceSearchService
import com.helio.api.protocols.assistant.AssistantProposal
import com.helio.api.protocols.patchsets.{PatchSet, PatchSetPreviewResponse}
import com.helio.api.protocols.proposals.{DashboardProposal, ProposalPanel}
import com.helio.api.protocols.sources.{SqlInferRequest, TestConnectionResponse}
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.model._
import com.helio.infrastructure.ai.ClaudeContentBlock
import com.helio.infrastructure.persistence.assistant.AssistantConversationRepository
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.{any, eq => meq}
import org.mockito.Mockito.{mock, verify, when}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import java.util.UUID
import scala.concurrent.Future

/** Unit coverage for `AssistantToolExecutor.execute` (HEL-662 tasks.md section 4), dispatched
 *  directly — no `ClaudeClient`/transport involved, so these tests exercise the dispatch table
 *  itself (parse-error handling, the DataType capability-merge payload) without needing a scripted
 *  Claude loop. Zero real network calls and zero real database: every collaborator below is either a
 *  mocked `DataTypeRepository`/`DataTypeRowRepository` (plain, non-final, Mockito-mockable) or a REAL
 *  service instance built on top of them — mirrors `DashboardProposalServiceValidateSpec`'s
 *  established "mocked repos, real service" style. */
class AssistantToolExecutorSpec extends AnyWordSpec with Matchers with AssistantToolExecutorSupport {

  "execute" should {

    "return Left for an unknown tool name" in {
      val executor = newExecutor()
      await(executor.execute("delete_dashboard", JsObject.empty)) shouldBe a[Left[_, _]]
    }
  }

  "execute(\"get_resource\", ...)" should {

    // Task 6.9 — an unparseable `type` argument is fed back as an error tool_result, not a thrown
    // exception (the `await` below would itself fail if execute threw instead of resolving Left).
    "return Left, not throw, for an unparseable resourceType" in {
      val executor = newExecutor()
      val input     = JsObject("id" -> JsString("abc"), "type" -> JsString("bogus"))

      val result = await(executor.execute("get_resource", input))

      result shouldBe a[Left[_, _]]
    }

    "return Left for a missing id" in {
      val executor = newExecutor()
      val input     = JsObject("type" -> JsString("dataType"))

      await(executor.execute("get_resource", input)) shouldBe a[Left[_, _]]
    }

    // Task 6.11 — nests `detail`/`panelCapabilities` under DISTINCT keys, and BOTH `columns` arrays
    // (the DataType detail's semanticRole-bearing columns AND the capability response's columns)
    // survive intact, not just that panelCapabilities is present (design.md D3a).
    "nest detail and panelCapabilities as distinct keys for a DataType, both columns arrays intact" in {
      // HEL-904 task 3.11/3.12/4.1: `get_resource(type = "dataType")`'s "detail" half resolves
      // through `WorkspaceSearchService`'s Output branch, and `PanelCapabilityService`'s
      // "panelCapabilities" half now ALSO resolves through `OutputRepository`/
      // `NodeSnapshotRepository` (`DataTypeRepository`/`DataTypeRowRepository` no longer exist)
      // -- so a single `outRepo` stub drives both halves.
      val outRepo = mock(classOf[OutputRepository])
      when(outRepo.findByIdOwned(OutputId(outputId.value), user))
        .thenReturn(Future.successful(Some(pipelineOutput(OutputId(outputId.value)))))

      val executor = newExecutor(outputRepo = outRepo)
      val input     = JsObject("id" -> JsString(outputId.value), "type" -> JsString("dataType"))

      val result = await(executor.execute("get_resource", input))

      result shouldBe a[Right[_, _]]
      val payload = result.toOption.get.parseJson.asJsObject
      payload.fields.keySet should contain allOf ("detail", "panelCapabilities")

      val detailColumns = asJsObjectVector(payload.fields("detail").asJsObject.fields("columns"))
      detailColumns should have size 1
      detailColumns.head.fields.keySet should contain("semanticRole")
      detailColumns.head.fields("name") shouldBe JsString("amount")

      val capabilityColumns = asJsObjectVector(payload.fields("panelCapabilities").asJsObject.fields("columns"))
      capabilityColumns should have size 1
      capabilityColumns.head.fields.keySet should not contain "semanticRole"
      capabilityColumns.head.fields("name") shouldBe JsString("amount")
    }
  }

  "execute(\"propose_dashboard\", ...)" should {

    "return Left for unparseable input without touching the proposal service" in {
      val executor = newExecutor()
      val input     = JsObject("dashboardName" -> JsNumber(1)) // wrong type, and 'panels' missing

      await(executor.execute("propose_dashboard", input)) shouldBe a[Left[_, _]]
    }

    // HEL-700 tasks.md 3.3 (design.md D4) — decode failure increments proposeDecodeFailures AND
    // proposeAttempts, never proposeValidationFailures.
    "increment proposeAttempts and proposeDecodeFailures (not proposeValidationFailures) for unparseable input" in {
      val executor = newExecutor()
      val input     = JsObject("dashboardName" -> JsNumber(1))

      await(executor.execute("propose_dashboard", input))

      executor.proposeAttempts shouldBe 1
      executor.proposeDecodeFailures shouldBe 1
      executor.proposeValidationFailures shouldBe 0
    }

    "validate, capture the proposal on success, and echo it back as the tool_result" in {
      val outRepo = mock(classOf[OutputRepository])
      when(outRepo.findByIdOwned(OutputId(outputId.value), user)).thenReturn(Future.successful(Some(pipelineOutput(OutputId(outputId.value)))))
      val executor = newExecutor(outputRepo = outRepo)

      val panel    = ProposalPanel(
        title = "Total", `type` = "output", outputId = Some(outputId.value),
        fieldMapping = Some(JsObject("value" -> JsString("amount"))), aggregation = None, content = None,
        url = None, orientation = None, chartType = None, xAxisLabel = None, yAxisLabel = None,
        seriesColors = None, label = None, unit = None, sort = None, layout = None, config = None
      )
      val proposal = DashboardProposal("Sales", Vector(panel))
      val input     = executorJson.dashboardProposalFormat.write(proposal)

      val result = await(executor.execute("propose_dashboard", input))

      result shouldBe a[Right[_, _]]
      executor.proposal shouldBe Some(AssistantProposal.Dashboard(proposal))

      // HEL-700 tasks.md 3.3 — a clean call counts as an attempt with zero failures.
      executor.proposeAttempts shouldBe 1
      executor.proposeDecodeFailures shouldBe 0
      executor.proposeValidationFailures shouldBe 0
    }

    // HEL-700 tasks.md 3.3 (design.md D4) — a decodable but semantically-invalid proposal (its
    // outputId resolves to nothing) increments proposeValidationFailures, never
    // proposeDecodeFailures — decode already succeeded before validate ever ran.
    "increment proposeAttempts and proposeValidationFailures (not proposeDecodeFailures) when validate rejects a decodable proposal" in {
      val outRepo = mock(classOf[OutputRepository])
      when(outRepo.findByIdOwned(OutputId(outputId.value), user)).thenReturn(Future.successful(None))
      val executor = newExecutor(outputRepo = outRepo)

      val panel    = ProposalPanel(
        title = "Total", `type` = "output", outputId = Some(outputId.value),
        fieldMapping = Some(JsObject("value" -> JsString("amount"))), aggregation = None, content = None,
        url = None, orientation = None, chartType = None, xAxisLabel = None, yAxisLabel = None,
        seriesColors = None, label = None, unit = None, sort = None, layout = None, config = None
      )
      val proposal = DashboardProposal("Sales", Vector(panel))
      val input     = executorJson.dashboardProposalFormat.write(proposal)

      val result = await(executor.execute("propose_dashboard", input))

      result shouldBe a[Left[_, _]]
      executor.proposeAttempts shouldBe 1
      executor.proposeDecodeFailures shouldBe 0
      executor.proposeValidationFailures shouldBe 1
    }
  }

  "execute(\"propose_pipeline\", ...)" should {

    "return Left for unparseable input without touching the proposal service" in {
      val executor = newExecutor()
      await(executor.execute("propose_pipeline", JsObject("pipelineName" -> JsNumber(1)))) shouldBe a[Left[_, _]]
    }
  }

  "execute(\"propose_combined\", ...)" should {

    // combinedProposalService is null here — a reached call would NPE. Left proves decode runs
    // (and fails) BEFORE the service is ever touched (task 4.3's "decode -> validate" ordering).
    "return Left for unparseable input without touching the combined proposal service" in {
      val executor = newExecutor()
      await(executor.execute("propose_combined", JsObject("pipeline" -> JsNumber(1)))) shouldBe a[Left[_, _]]
    }
  }

  "execute(\"propose_patch_set\", ...)" should {

    // patchSetPreviewService is null here — same "decode before dispatch" proof as propose_combined.
    "return Left for unparseable input without touching the patch-set preview service" in {
      val executor = newExecutor()
      await(executor.execute("propose_patch_set", JsObject("edits" -> JsNumber(1)))) shouldBe a[Left[_, _]]
    }
  }

  "execute(\"propose_patch_set\", ...) fingerprints (HEL-1458)" should {

    "discard a model-emitted fingerprint before previewing and capture the stripped patch set" in {
      val previewService = mock(classOf[PatchSetPreviewService])
      when(previewService.preview(any[PatchSet](), any[AuthenticatedUser](), any[SchemaUnit]()))
        .thenReturn(Future.successful(Right(PatchSetPreviewResponse(Vector.empty))))
      val executor = newExecutor(patchSetPreviewService = previewService)
      val input = JsObject(
        "edits" -> JsArray(JsObject(
          "target" -> JsObject("kind" -> JsString("panel"), "id" -> JsString("p1"), "fingerprint" -> JsString("v1:model-invented")),
          "op"     -> JsString("update"),
          "patch"  -> JsObject("title" -> JsString("T"))
        ))
      )

      await(executor.execute("propose_patch_set", input)) shouldBe a[Right[_, _]]

      val captor = ArgumentCaptor.forClass(classOf[PatchSet])
      verify(previewService).preview(captor.capture(), any[AuthenticatedUser](), any[SchemaUnit]())
      captor.getValue.edits.head.target.fingerprint shouldBe None
      executor.proposal.collect { case AssistantProposal.Patch(patchSet, _) => patchSet.edits.head.target.fingerprint } shouldBe Some(None)
    }
  }

  "execute(\"propose_patch_set\", ...) proposalId (HEL-1522)" should {

    def patchInput(extra: (String, JsValue)*): JsObject = JsObject(Map(
      "edits" -> JsArray(JsObject(
        "target" -> JsObject("kind" -> JsString("panel"), "id" -> JsString("p1")),
        "op"     -> JsString("update"),
        "patch"  -> JsObject("title" -> JsString("T"))
      ))
    ) ++ extra)

    def executorWithPreview(): AssistantToolExecutor = {
      val previewService = mock(classOf[PatchSetPreviewService])
      when(previewService.preview(any[PatchSet](), any[AuthenticatedUser](), any[SchemaUnit]()))
        .thenReturn(Future.successful(Right(PatchSetPreviewResponse(Vector.empty))))
      newExecutor(patchSetPreviewService = previewService)
    }

    "mint a UUID proposalId, return it in the tool result and capture the same id" in {
      val executor = executorWithPreview()
      val result   = await(executor.execute("propose_patch_set", patchInput())).toOption.get.parseJson.asJsObject
      val minted   = result.fields("proposalId").asInstanceOf[JsString].value
      UUID.fromString(minted).toString shouldBe minted
      executor.proposal.collect { case AssistantProposal.Patch(patchSet, _) => patchSet.proposalId } shouldBe Some(Some(minted))
    }

    // Producer-side pin of the stored transcript shape the review hand-off reads (`extractProposal`).
    "persist the tool result as a tool_result block whose string content carries the minted proposalId" in {
      val executor = executorWithPreview()
      val content  = await(executor.execute("propose_patch_set", patchInput())).toOption.get
      val stored = AssistantConversationRepository.claudeContentBlockFormat
        .write(ClaudeContentBlock.ToolResult("tu-1", content, isError = false)).asJsObject
      stored.fields.keySet shouldBe Set("blockType", "toolUseId", "content", "isError")
      stored.fields("blockType") shouldBe JsString("tool_result")
      val body = stored.fields("content").asInstanceOf[JsString].value.parseJson.asJsObject
      body.fields("proposalId") shouldBe JsString(executor.proposal.collect { case AssistantProposal.Patch(ps, _) => ps.proposalId.get }.get)
      body.fields should contain key "edits"
    }

    "replace a model-written proposalId, including one that is not a UUID, without failing the proposal" in {
      Seq(JsString("model-wrote-this"), JsString(UUID.randomUUID().toString), JsNumber(7)).foreach { written =>
        val executor = executorWithPreview()
        val result   = await(executor.execute("propose_patch_set", patchInput("proposalId" -> written)))
        result shouldBe a[Right[_, _]]
        val minted = result.toOption.get.parseJson.asJsObject.fields("proposalId")
        minted should not be written
        executor.proposal.collect { case AssistantProposal.Patch(patchSet, _) => patchSet.proposalId.map(JsString(_)) } shouldBe Some(Some(minted))
      }
    }
  }

  // HEL-756 tasks.md 2.3 — dispatches to sourceService.testRest/testSql and echoes back the
  // TestConnectionResponse JSON either way (ok = true or ok = false is a normal Right, never a
  // Left — mirrors ConnectionTest.run's own "domain outcome, not HTTP error" framing).
  "execute(\"test_connection\", ...)" should {

    "dispatch a rest_api call to sourceService.testRest and return ok = true on success" in {
      val config         = restConfig()
      val sourceService = mock(classOf[SourceService])
      when(sourceService.testRest(config, user)).thenReturn(Future.successful(Right(TestConnectionResponse(ok = true, error = None))))
      val executor = newExecutor(sourceService = sourceService)

      val input  = JsObject("type" -> JsString("rest_api"), "config" -> executorJson.restApiConfigPayloadFormat.write(config))
      val result = await(executor.execute("test_connection", input))

      result shouldBe a[Right[_, _]]
      result.toOption.get.parseJson.asJsObject.fields("ok") shouldBe JsBoolean(true)
    }

    "dispatch a rest_api call to sourceService.testRest and return ok = false (e.g. DNS failure) as a normal Right" in {
      val config         = restConfig("https://lm-api-reads.espn.com/does-not-resolve")
      val sourceService = mock(classOf[SourceService])
      when(sourceService.testRest(config, user)).thenReturn(Future.successful(Right(TestConnectionResponse(ok = false, error = Some("DNS resolution failed")))))
      val executor = newExecutor(sourceService = sourceService, typedHosts = Set(HostKey("lm-api-reads.espn.com", 443)))

      val input  = JsObject("type" -> JsString("rest_api"), "config" -> executorJson.restApiConfigPayloadFormat.write(config))
      val result = await(executor.execute("test_connection", input))

      result shouldBe a[Right[_, _]]
      result.toOption.get.parseJson.asJsObject.fields("ok") shouldBe JsBoolean(false)
    }

    "dispatch a sql call to sourceService.testSql and return the TestConnectionResponse JSON on success" in {
      val config         = sqlConfig()
      val sourceService = mock(classOf[SourceService])
      when(sourceService.testSql(SqlInferRequest("sql", config))).thenReturn(Future.successful(Right(TestConnectionResponse(ok = true, error = None))))
      val executor = newExecutor(sourceService = sourceService)

      val input  = JsObject("type" -> JsString("sql"), "config" -> executorJson.sqlSourceConfigPayloadFormat.write(config))
      val result = await(executor.execute("test_connection", input))

      result shouldBe a[Right[_, _]]
      result.toOption.get.parseJson.asJsObject.fields("ok") shouldBe JsBoolean(true)
    }

    "dispatch a sql call to sourceService.testSql and return ok = false as a normal Right" in {
      val config         = sqlConfig()
      val sourceService = mock(classOf[SourceService])
      when(sourceService.testSql(SqlInferRequest("sql", config))).thenReturn(Future.successful(Right(TestConnectionResponse(ok = false, error = Some("connection refused")))))
      val executor = newExecutor(sourceService = sourceService)

      val input  = JsObject("type" -> JsString("sql"), "config" -> executorJson.sqlSourceConfigPayloadFormat.write(config))
      val result = await(executor.execute("test_connection", input))

      result shouldBe a[Right[_, _]]
      result.toOption.get.parseJson.asJsObject.fields("ok") shouldBe JsBoolean(false)
    }

    "return Left for an unrecognized type without touching sourceService" in {
      val sourceService = mock(classOf[SourceService])
      val executor       = newExecutor(sourceService = sourceService)

      val input  = JsObject("type" -> JsString("csv"), "config" -> JsObject.empty)
      val result = await(executor.execute("test_connection", input))

      result shouldBe a[Left[_, _]]
    }
  }
}
