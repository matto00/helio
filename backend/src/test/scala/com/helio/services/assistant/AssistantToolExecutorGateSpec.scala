package com.helio.services.assistant

import com.helio.services.assistant.AssistantToolExecutor
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.services.pipelines.PipelineProposalService
import com.helio.services.proposals.{CombinedProposalService, DashboardProposalService}
import com.helio.services.sources.SourceService
import com.helio.services.workspace.WorkspaceSearchService
import com.helio.api.protocols.proposals.{CombinedProposal, DashboardProposal}
import com.helio.services.ServiceError
import com.helio.api.protocols.sources.{CreateSourceRequest, SqlCreateSourceRequest, CsvSourceConfigPayload, RestApiConfigPayload, SqlInferRequest, TestConnectionResponse}
import com.helio.api.protocols.pipelines.{CreatePipelineTransactionalOutputRequest, CreatePipelineTransactionalStepRequest, PipelineProposalSource}
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import org.mockito.ArgumentMatchers.{any, eq => meq}
import org.mockito.Mockito.{mock, verify, when}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import scala.concurrent.Future

/** HEL-1975: the `test_connection` gate and propose-call counter tests of [[AssistantToolExecutorSpec]]; same subjects,
 *  shared fixtures in [[AssistantToolExecutorSupport]]. */
class AssistantToolExecutorGateSpec extends AnyWordSpec with Matchers with AssistantToolExecutorSupport {

  // HEL-756 tasks.md 2.4-2.7 (design.md D1/D4, spec's "must be connection-tested before its
  // proposal finalizes" requirement) — the structural gate `requireVerifiedInlineSource` applies
  // ahead of `propose_pipeline`/`propose_combined`'s underlying `validate` call.
  "the test_connection gate on propose_pipeline/propose_combined" should {

    // Task 2.4 — an untested inline rest_api source is rejected as an isError-bound Left asking for
    // test_connection. If the gate had NOT intercepted, PipelineProposalService.validate would have
    // returned Right (the fixture is otherwise structurally well-formed and touches no null
    // collaborator for an inline source) — a Left here can ONLY be this gate's rejection.
    "reject propose_pipeline for an untested inline rest_api source, never reaching validate's success path" in {
      val executor = newExecutor()
      val proposal  = pipelineProposalWith(inlineRestSource(restConfig()))

      val result = await(executor.execute("propose_pipeline", executorJson.pipelineProposalFormat.write(proposal)))

      result shouldBe a[Left[_, _]]
      result.left.toOption.get should include("test_connection")
      executor.proposeValidationFailures shouldBe 1
    }

    "reject propose_pipeline for an untested inline sql source the same way" in {
      val executor = newExecutor()
      val proposal  = pipelineProposalWith(inlineSqlSource(sqlConfig()))

      val result = await(executor.execute("propose_pipeline", executorJson.pipelineProposalFormat.write(proposal)))

      result shouldBe a[Left[_, _]]
      result.left.toOption.get should include("test_connection")
    }

    // propose_combined: combinedProposalService is null by default here — a call that actually
    // reached combinedProposalService.validate would NPE; a clean Left proves the gate intercepted
    // (`proposal.pipeline.roots`) before that call ever happened.
    "reject propose_combined for an untested inline rest_api pipeline.roots entry, never reaching combinedProposalService" in {
      val executor = newExecutor()
      val pipeline  = pipelineProposalWith(inlineRestSource(restConfig()))
      val dashboard = DashboardProposal("Overview", Vector.empty)
      val combined  = CombinedProposal(pipeline, dashboard)

      val result = await(executor.execute("propose_combined", executorJson.combinedProposalFormat.write(combined)))

      result shouldBe a[Left[_, _]]
      result.left.toOption.get should include("test_connection")
    }

    // Task 2.5 — a test_connection success followed by propose_pipeline with the IDENTICAL config
    // proceeds to validate normally (Right), unaffected by the new gate.
    "let propose_pipeline proceed to validate after a prior test_connection success for the identical rest_api config" in {
      val config          = restConfig()
      val sourceServiceM  = mock(classOf[SourceService])
      when(sourceServiceM.testRest(config, user)).thenReturn(Future.successful(Right(TestConnectionResponse(ok = true, error = None))))
      // HEL-1638: validate now dry-runs the inline root's schema through the source service; the fetch itself is not under test here.
      when(sourceServiceM.dryRunRestSchema(any[CreateSourceRequest](), any[AuthenticatedUser](), any[SchemaUnit](), any[() => Either[ServiceError, Unit]]()))
        .thenReturn(Future.successful(Right(SourceService.InlineDryRunSchema(Vector.empty, None))))
      val executor = newExecutor(sourceService = sourceServiceM)

      await(executor.execute("test_connection", JsObject("type" -> JsString("rest_api"), "config" -> executorJson.restApiConfigPayloadFormat.write(config))))

      val proposal = pipelineProposalWith(inlineRestSource(config))
      val result    = await(executor.execute("propose_pipeline", executorJson.pipelineProposalFormat.write(proposal)))

      result shouldBe a[Right[_, _]]
      executor.proposeValidationFailures shouldBe 0
    }

    // HEL-1727: an oversized remote error body from the propose-time schema fetch is capped before it becomes the
    // `is_error` tool_result the model reads back.
    "bound the is_error tool_result when the dry-run schema fetch fails with an oversized remote body" in {
      val config         = restConfig()
      val sourceServiceM = mock(classOf[SourceService])
      when(sourceServiceM.testRest(config, user)).thenReturn(Future.successful(Right(TestConnectionResponse(ok = true, error = None))))
      when(sourceServiceM.dryRunRestSchema(any[CreateSourceRequest](), any[AuthenticatedUser](), any[SchemaUnit](), any[() => Either[ServiceError, Unit]]()))
        .thenReturn(Future.successful(Right(SourceService.InlineDryRunSchema(Vector.empty, Some("HTTP 500: " + ("x" * 100000))))))
      val realPipeline = new PipelineProposalService(sourceServiceM, null, null, null, null, null, SourceFetchBudget.default())
      val executor     = newExecutor(sourceService = sourceServiceM, pipelineProposalServiceOverride = realPipeline)

      await(executor.execute("test_connection", JsObject("type" -> JsString("rest_api"), "config" -> executorJson.restApiConfigPayloadFormat.write(config))))

      val chart = CreatePipelineTransactionalOutputRequest(
        None, "chart", "Out", Some("""{"chartType":"bar","fieldMapping":{"xAxis":"x","yAxis":"y"}}""".parseJson.asJsObject), None
      )
      val proposal = pipelineProposalWith(inlineRestSource(config)).copy(outputs = Vector(chart))
      val result   = await(executor.execute("propose_pipeline", executorJson.pipelineProposalFormat.write(proposal)))

      result shouldBe a[Left[_, _]]
      val content = result.left.toOption.get
      content should include("could not read the source schema")
      content should include("[truncated]")
      content.length should be < 1500
    }

    "let propose_combined proceed to validate after a prior test_connection success for the identical sql config" in {
      val config         = sqlConfig()
      val sourceServiceM = mock(classOf[SourceService])
      when(sourceServiceM.testSql(SqlInferRequest("sql", config))).thenReturn(Future.successful(Right(TestConnectionResponse(ok = true, error = None))))
      when(sourceServiceM.dryRunSqlSchema(any[SqlCreateSourceRequest](), any[AuthenticatedUser](), any[SchemaUnit](), any[() => Either[ServiceError, Unit]]()))
        .thenReturn(Future.successful(Right(SourceService.InlineDryRunSchema(Vector.empty, None))))
      val realCombined = new CombinedProposalService(
        new PipelineProposalService(sourceServiceM, null, null, null, null, null, SourceFetchBudget.default()),
        new DashboardProposalService(null, null, mock(classOf[OutputRepository]))
      )
      val executor = newExecutor(combinedProposalService = realCombined, sourceService = sourceServiceM)

      await(executor.execute("test_connection", JsObject("type" -> JsString("sql"), "config" -> executorJson.sqlSourceConfigPayloadFormat.write(config))))

      val pipeline  = pipelineProposalWith(inlineSqlSource(config))
      val dashboard = DashboardProposal("Overview", Vector.empty)
      val combined  = CombinedProposal(pipeline, dashboard)
      val result     = await(executor.execute("propose_combined", executorJson.combinedProposalFormat.write(combined)))

      result shouldBe a[Right[_, _]]
    }

    // Task 2.6 — a failed test_connection never verifies the config; a config edited after a
    // successful test is also still rejected (verification is exact-equality, never fuzzy).
    "still reject propose_pipeline after a test_connection call that returned ok = false" in {
      val config         = restConfig()
      val sourceServiceM = mock(classOf[SourceService])
      when(sourceServiceM.testRest(config, user)).thenReturn(Future.successful(Right(TestConnectionResponse(ok = false, error = Some("connection refused")))))
      val executor = newExecutor(sourceService = sourceServiceM)

      await(executor.execute("test_connection", JsObject("type" -> JsString("rest_api"), "config" -> executorJson.restApiConfigPayloadFormat.write(config))))

      val proposal = pipelineProposalWith(inlineRestSource(config))
      val result    = await(executor.execute("propose_pipeline", executorJson.pipelineProposalFormat.write(proposal)))

      result shouldBe a[Left[_, _]]
      result.left.toOption.get should include("test_connection")
    }

    // HEL-1900: wire-JSON helpers; the proposal is what the model sends, so pagination must survive decode.
    def pagedExecutor(testedPagination: Option[String]): AssistantToolExecutor = {
      val tested = restConfigJson(testedPagination)
      val sourceServiceM = mock(classOf[SourceService])
      when(sourceServiceM.testRest(tested.convertTo[RestApiConfigPayload](executorJson.restApiConfigPayloadFormat), user))
        .thenReturn(Future.successful(Right(TestConnectionResponse(ok = true, error = None))))
      when(sourceServiceM.dryRunRestSchema(any[CreateSourceRequest](), any[AuthenticatedUser](), any[SchemaUnit](), any[() => Either[ServiceError, Unit]]()))
        .thenReturn(Future.successful(Right(SourceService.InlineDryRunSchema(Vector.empty, None))))
      val real = new CombinedProposalService(
        new PipelineProposalService(sourceServiceM, null, null, null, null, null, SourceFetchBudget.default()),
        new DashboardProposalService(null, null, mock(classOf[OutputRepository]))
      )
      val executor = newExecutor(combinedProposalService = real, sourceService = sourceServiceM)
      await(executor.execute("test_connection", JsObject("type" -> JsString("rest_api"), "config" -> tested)))
      executor
    }

    "accept propose_pipeline for a paged rest_api config verified with the same pagination, and emit it (HEL-1900)" in {
      val executor = pagedExecutor(Some(pagedJson))
      val result   = await(executor.execute("propose_pipeline", pipelineJson(Some(pagedJson))))
      result shouldBe a[Right[_, _]]
      emittedPagination(result.toOption.get) shouldBe Some(pagedJson.parseJson)
    }

    "accept propose_combined for a paged rest_api config verified with the same pagination, and emit it (HEL-1900)" in {
      val executor = pagedExecutor(Some(pagedJson))
      val combined = JsObject("pipeline" -> pipelineJson(Some(pagedJson)), "dashboard" -> """{"dashboardName":"D","panels":[]}""".parseJson)
      val result   = await(executor.execute("propose_combined", combined))
      result shouldBe a[Right[_, _]]
      emittedPagination(result.toOption.get.parseJson.asJsObject.fields("pipeline").compactPrint) shouldBe Some(pagedJson.parseJson)
    }

    "refuse propose_pipeline and propose_combined as unverified when the tested config had no pagination (HEL-1900)" in {
      val executor = pagedExecutor(None)
      val p = await(executor.execute("propose_pipeline", pipelineJson(Some(pagedJson))))
      p shouldBe a[Left[_, _]]
      p.left.toOption.get should include("test_connection")
      val combined = JsObject("pipeline" -> pipelineJson(Some(pagedJson)), "dashboard" -> """{"dashboardName":"D","panels":[]}""".parseJson)
      await(executor.execute("propose_combined", combined)).left.toOption.get should include("test_connection")
    }

    // GUARD (green on main: spray reads an explicit null as absent): null on the tested side equals absent on the proposed side.
    "treat pagination null on the proposed config as absent on the tested one (guard, HEL-1900)" in {
      val executor = pagedExecutor(None)
      await(executor.execute("propose_pipeline", pipelineJson(Some("null")))) shouldBe a[Right[_, _]]
    }

    "treat pagination null on the tested config as absent on the proposed one (guard, HEL-1900)" in {
      val executor = pagedExecutor(Some("null"))
      await(executor.execute("propose_pipeline", pipelineJson(None))) shouldBe a[Right[_, _]]
    }

    "still reject propose_pipeline when the config was edited after a successful test_connection call" in {
      val testedConfig = restConfig("https://api.example.com/v1")
      val editedConfig = restConfig("https://api.example.com/v2")
      val sourceServiceM = mock(classOf[SourceService])
      when(sourceServiceM.testRest(testedConfig, user)).thenReturn(Future.successful(Right(TestConnectionResponse(ok = true, error = None))))
      val executor = newExecutor(sourceService = sourceServiceM)

      await(executor.execute("test_connection", JsObject("type" -> JsString("rest_api"), "config" -> executorJson.restApiConfigPayloadFormat.write(testedConfig))))

      val proposal = pipelineProposalWith(inlineRestSource(editedConfig))
      val result    = await(executor.execute("propose_pipeline", executorJson.pipelineProposalFormat.write(proposal)))

      result shouldBe a[Left[_, _]]
      result.left.toOption.get should include("test_connection")
    }

    // Task 2.7 — sourceId and inline csv/static sources bypass the gate entirely; no test_connection
    // call is required for any of them.
    "let propose_pipeline proceed to validate for a sourceId-referenced source with no test_connection call" in {
      val dataSourceRepo = mock(classOf[DataSourceRepository])
      val existing         = RestSource(DataSourceId("src_existing"), "Existing REST", ownerId, now, now, RestApiConfig(connectorId = "conn-1", endpoint = "https://api.example.com", method = "GET", headers = Map.empty))
      when(dataSourceRepo.findByIdOwned(DataSourceId("src_existing"), user)).thenReturn(Future.successful(Some(existing)))
      val realPipelineService = new PipelineProposalService(null, null, null, null, dataSourceRepo, null, SourceFetchBudget.default())
      val executor              = newExecutor(pipelineProposalServiceOverride = realPipelineService)

      val proposal = pipelineProposalWith(sourceIdSource("src_existing"))
      val result    = await(executor.execute("propose_pipeline", executorJson.pipelineProposalFormat.write(proposal)))

      result shouldBe a[Right[_, _]]
    }

    // HEL-1638 task 1.3 (red first): a propose whose Output maps a missing column is a Left naming the available
    // columns (the assistant loop turns a Left into an is_error tool_result), and nothing is captured.
    "reject propose_pipeline whose Output maps a column absent at its node, naming the available columns, capturing nothing (HEL-1638)" in {
      val dataSourceRepo = mock(classOf[DataSourceRepository])
      val rosters = DatasetSource(DataSourceId("src_rosters"), "Rosters", ownerId, now, now,
        inferredSchema = Vector(SchemaField("roster_id", "string"), SchemaField("owner_id", "string")))
      when(dataSourceRepo.findByIdOwned(DataSourceId("src_rosters"), user)).thenReturn(Future.successful(Some(rosters)))
      val executor = newExecutor(pipelineProposalServiceOverride = new PipelineProposalService(null, null, null, null, dataSourceRepo, null, SourceFetchBudget.default()))
      val base = pipelineProposalWith(sourceIdSource("src_rosters"))
      val proposal = base.copy(
        steps = Vector(CreatePipelineTransactionalStepRequest("sel", "select", """{"fields":["roster_id","owner_id"]}""".parseJson.asJsObject)),
        outputs = Vector(CreatePipelineTransactionalOutputRequest(Some("sel"), "chart", "Teams",
          Some("""{"chartType":"bar","fieldMapping":{"xAxis":"display_name","yAxis":"roster_id"}}""".parseJson.asJsObject)))
      )
      val result = await(executor.execute("propose_pipeline", executorJson.pipelineProposalFormat.write(proposal)))
      val message = result.swap.toOption.getOrElse(fail("accepted"))
      message should include("display_name")
      message should include("Available columns: owner_id, roster_id")
    }

    "let propose_pipeline proceed to validate for an inline static source with no test_connection call" in {
      val executor = newExecutor()
      val proposal  = pipelineProposalWith(inlineDatasetSource())

      val result = await(executor.execute("propose_pipeline", executorJson.pipelineProposalFormat.write(proposal)))

      result shouldBe a[Right[_, _]]
    }

    "let propose_pipeline proceed to validate for an inline csv source with no test_connection call" in {
      val csvSource = PipelineProposalSource(
        sourceId = None, `type` = Some(DataSourceKind.Csv), name = Some("Inline CSV"),
        csvConfig = Some(CsvSourceConfigPayload("uploads/example.csv")), restConfig = None, sqlConfig = None, staticConfig = None
      )
      val executor = newExecutor()
      val proposal  = pipelineProposalWith(csvSource)

      val result = await(executor.execute("propose_pipeline", executorJson.pipelineProposalFormat.write(proposal)))

      // HEL-1638: validate now runs apply's inline-csv rejection, so this is a Left -- carrying apply's csv message,
      // NOT the test_connection gate's, which is what proves the gate was bypassed.
      result.swap.toOption.getOrElse(fail("accepted")) should include("inline csv sources are not supported")
    }
  }

  // HEL-700 tasks.md 3.3 (design.md D4) — find/get_resource dispatch paths never touch the
  // propose-call counters, even across multiple calls.
  "propose-call counters" should {

    "stay at zero across find and get_resource calls" in {
      // HEL-904 task 3.12/3.2/4.1: `find`/`get_resource`'s "dataType" resourceType now resolves
      // through `OutputRepository`, not `dataTypeService`/`DataTypeRepository` (removed outright).
      val outRepo = mock(classOf[OutputRepository])
      when(outRepo.findByIdOwned(OutputId(outputId.value), user))
        .thenReturn(Future.successful(Some(pipelineOutput(OutputId(outputId.value)))))
      when(outRepo.findAllByOwner(ownerId, Page.Default)).thenReturn(Future.successful(PagedResult(Vector.empty, 0, 0, 200)))
      val executor = newExecutor(outputRepo = outRepo)

      // resourceTypes restricted to "dataType" only — this executor's other 4 WorkspaceSearchService
      // collaborators (dashboard/dataSource/pipeline/metric) are null (mirrors this file's own
      // established null-unused pattern); an unrestricted find would NPE on one of them.
      await(executor.execute("find", JsObject("query" -> JsString("orders"), "resourceTypes" -> JsArray(JsString("dataType")))))
      await(executor.execute("get_resource", JsObject("id" -> JsString(outputId.value), "type" -> JsString("dataType"))))

      executor.proposeAttempts shouldBe 0
      executor.proposeDecodeFailures shouldBe 0
      executor.proposeValidationFailures shouldBe 0
    }
  }
}
