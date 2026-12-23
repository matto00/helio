package com.helio.services.assistant

import com.helio.api.protocols.assistant.AssistantTurnResult
import com.helio.api.protocols.patchsets.{Edit, EditTarget, PatchSet, PatchSetProtocol}
import com.helio.api.protocols.proposals.{CombinedProposal, CombinedProposalProtocol, DashboardProposal}
import com.helio.api.protocols.sources.{SqlInferRequest, SqlSourceConfigPayload, TestConnectionResponse}
import com.helio.api.protocols.pipelines.{PipelineProposal, PipelineProposalSource}
import com.helio.domain.connectors.SqlTls
import com.helio.infrastructure.ai._
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.auth.AccessChecker
import com.helio.services.panels.PanelCapabilityService
import com.helio.services.patchsets.PatchSetPreviewService
import com.helio.services.pipelines.PipelineProposalService
import com.helio.services.proposals.{CombinedProposalService, DashboardProposalService}
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.services.sources.SourceService
import com.helio.services.workspace.WorkspaceSearchService
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.{mock, never, times, verify, when}
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.Future

/** HEL-2011 design D4/D5/D7: the assistant never sends `tlsMode` other than `verify` unless the user asked for it in their own
 *  words, on every path that can carry a SQL config. Drives `AssistantService.converse` with a scripted transport: no live
 *  model, no API key. A scripted transport cannot prove what a live model says; the "asks the user" requirement is proven
 *  at the tool-result level only. */
class AssistantTlsInsecureConsentSpec extends AnyWordSpec with AssistantServiceTestSupport {

  private object Json extends CombinedProposalProtocol with PatchSetProtocol

  private val hostUrl     = "postgresql://db.example.com:5432/app"
  private val notAsked    = s"Use the database at $hostUrl"
  private val asked       = s"Use insecure for $hostUrl"

  private class Fixture {
    val source: SourceService = mock(classOf[SourceService])
    when(source.testSql(any())).thenReturn(Future.successful(Right(TestConnectionResponse(ok = true, error = None))))
    when(source.dryRunSqlSchema(any(), any(), any(), any())).thenReturn(Future.successful(Right(SourceService.InlineDryRunSchema(Vector.empty, None))))

    private val search: WorkspaceSearchService = mock(classOf[WorkspaceSearchService])
    private val outputRepo: OutputRepository   = mock(classOf[OutputRepository])
    private val pipelines                      = new PipelineProposalService(source, null, null, null, null, null, SourceFetchBudget.default())
    private val preview = new PatchSetPreviewService(
      mock(classOf[PanelRepository]), mock(classOf[DashboardRepository]), mock(classOf[DataSourceRepository]), mock(classOf[PipelineRepository]),
      mock(classOf[PipelineStepRepository]), mock(classOf[AccessChecker]), outputRepo, source, SourceFetchBudget.default()
    )

    def service(transport: ClaudeTransport): AssistantService =
      new AssistantService(
        new ClaudeClient(config(), transport), search, new PanelCapabilityService(outputRepo, null),
        new DashboardProposalService(null, null, outputRepo), pipelines,
        new CombinedProposalService(pipelines, new DashboardProposalService(null, null, outputRepo)), preview, source
      )

    def run(message: String, calls: (String, String, JsValue)*): AssistantTurnResult = {
      val tools = calls.map { case (id, name, input) => Future.successful(toolUseResponse(id, name, input)) }
      val transport = new FakeToolTransport((tools :+ Future.successful(finalTextResponse("Done."))).toVector)
      awaitRight(service(transport).converse(Seq.empty, message, user))
    }
  }

  private def sqlJson(mode: Option[JsValue]): JsObject =
    JsObject(
      Map(
        "dialect" -> JsString("postgresql"), "host" -> JsString("db.example.com"), "port" -> JsNumber(5432), "database" -> JsString("app"),
        "user" -> JsString("ro"), "password" -> JsString(""), "query" -> JsString("SELECT 1")
      ) ++ mode.map("tlsMode" -> _)
    )

  private def payload(mode: Option[JsValue]): SqlSourceConfigPayload = sqlJson(mode).convertTo[SqlSourceConfigPayload](Json.sqlSourceConfigPayloadFormat)

  private def testCall(mode: Option[JsValue]): JsValue = JsObject("type" -> JsString("sql"), "config" -> sqlJson(mode))

  private def pipeline(mode: Option[JsValue]): PipelineProposal =
    PipelineProposal(
      "P",
      Vector(PipelineProposalSource(None, Some("sql"), Some("Inline SQL"), None, None, Some(payload(mode)), None)),
      steps = Vector.empty, outputs = Vector.empty
    )

  private def pipelineCall(mode: Option[JsValue]): JsValue = Json.pipelineProposalFormat.write(pipeline(mode))
  private def combinedCall(mode: Option[JsValue]): JsValue =
    Json.combinedProposalFormat.write(CombinedProposal(pipeline(mode), DashboardProposal("Overview", Vector.empty)))

  private def patchCall(mode: Option[JsValue]): JsValue = {
    val root  = JsObject("type" -> JsString("sql"), "name" -> JsString("S"), "clientId" -> JsString("r0"), "sqlConfig" -> sqlJson(mode))
    val patch = JsObject("name" -> JsString("P"), "roots" -> JsArray(root))
    Json.patchSetFormat.write(PatchSet(None, Vector(Edit(EditTarget("pipeline", None), "create", None, None, None, None, None, Some(patch)))))
  }

  private def results(result: AssistantTurnResult, tool: String): Seq[ClaudeContentBlock.ToolResult] = {
    val ids = result.fullHistory.flatMap(_.content).collect { case tu: ClaudeContentBlock.ToolUse if tu.name == tool => tu.id }
    result.fullHistory.flatMap(_.content).collect { case tr: ClaudeContentBlock.ToolResult if ids.contains(tr.toolUseId) => tr }
  }

  private val insecure = Some(JsString("insecure"))

  private def refused(result: AssistantTurnResult, tool: String): Unit = {
    val r = results(result, tool)
    r should have size 1
    r.head.isError shouldBe true
    r.head.content should include(AssistantTlsConsent.RefusalMessage)
    result.proposal shouldBe None
  }

  "when the user did not ask for insecure" should {

    "refuse test_connection with tlsMode insecure, before any connection" in {
      val f = new Fixture
      val result = f.run(notAsked, ("c1", "test_connection", testCall(insecure)))
      verify(f.source, never()).testSql(any())
      refused(result, "test_connection")
    }

    "refuse an insecure config for an untyped, unsaved host with the consent refusal (the check runs before the host gate)" in {
      val f = new Fixture
      val result = f.run("Build me a dashboard", ("c1", "test_connection", testCall(insecure)))
      verify(f.source, never()).testSql(any())
      refused(result, "test_connection")
    }

    "refuse tlsMode \"INSECURE\" and tlsMode false the same way" in {
      Seq(JsString("INSECURE"), JsBoolean(false)).foreach { v =>
        val f = new Fixture
        val result = f.run(notAsked, ("c1", "test_connection", testCall(Some(v))))
        verify(f.source, never()).testSql(any())
        refused(result, "test_connection")
      }
    }

    "refuse a proposal of a config the model tested as insecure, with nothing captured (the consent check runs before the verified check)" in {
      val f = new Fixture
      val result = f.run(notAsked, ("c1", "test_connection", testCall(insecure)), ("p1", "propose_pipeline", pipelineCall(insecure)))
      verify(f.source, never()).dryRunSqlSchema(any(), any(), any(), any())
      refused(result, "propose_pipeline")
    }

    "refuse propose_pipeline with an inline insecure sql root, nothing validated or captured" in {
      val f = new Fixture
      val result = f.run(notAsked, ("p1", "propose_pipeline", pipelineCall(insecure)))
      verify(f.source, never()).dryRunSqlSchema(any(), any(), any(), any())
      refused(result, "propose_pipeline")
    }

    "refuse propose_combined with an inline insecure sql root" in {
      val f = new Fixture
      val result = f.run(notAsked, ("p1", "propose_combined", combinedCall(insecure)))
      verify(f.source, never()).dryRunSqlSchema(any(), any(), any(), any())
      refused(result, "propose_combined")
    }

    "refuse propose_patch_set with an inline insecure sql root of a pipeline create, before the preview fetches" in {
      val f = new Fixture
      val result = f.run(notAsked, ("p1", "propose_patch_set", patchCall(insecure)))
      verify(f.source, never()).dryRunSqlSchema(any(), any(), any(), any())
      refused(result, "propose_patch_set")
    }

    "still admit a verify or absent tlsMode (control)" in {
      val f = new Fixture
      val result = f.run(notAsked, ("c1", "test_connection", testCall(Some(JsString("verify")))), ("c2", "test_connection", testCall(None)))
      verify(f.source, times(2)).testSql(any())
      results(result, "test_connection").map(_.isError) shouldBe Seq(false, false)
    }

    "refuse a patch-set dataSource update that carries config.tlsMode (name-only, pinned)" in {
      val f = new Fixture
      val input = """{"edits":[{"target":{"kind":"dataSource","id":"src1"},"op":"update","patch":{"config":{"tlsMode":"insecure"}}}]}""".parseJson
      val result = f.run(asked, ("p1", "propose_patch_set", input))
      val r = results(result, "propose_patch_set")
      r.head.isError shouldBe true
      r.head.content should include("config")
      result.proposal shouldBe None
    }
  }

  "when the user asked for insecure" should {

    "test the connection with insecure and accept the proposal of that exact config" in {
      val f = new Fixture
      val result = f.run(asked, ("c1", "test_connection", testCall(insecure)), ("p1", "propose_pipeline", pipelineCall(insecure)))
      verify(f.source, times(1)).testSql(SqlInferRequest("sql", payload(insecure)))
      results(result, "test_connection").head.isError shouldBe false
      results(result, "propose_pipeline").head.isError shouldBe false
      result.proposal shouldBe defined
    }

    "preview a propose_patch_set insecure root once its config was tested" in {
      val f = new Fixture
      val result = f.run(asked, ("c1", "test_connection", testCall(insecure)), ("p1", "propose_patch_set", patchCall(insecure)))
      verify(f.source, times(1)).dryRunSqlSchema(any(), any(), any(), any())
      results(result, "propose_patch_set").head.isError shouldBe false
    }

    "count a request made in an earlier user turn of the conversation" in {
      val f = new Fixture
      val history = Seq(ClaudeToolMessage(ClaudeRole.User, Seq(ClaudeContentBlock.Text(asked))), ClaudeToolMessage(ClaudeRole.Assistant, Seq(ClaudeContentBlock.Text("Ok."))))
      val transport = new FakeToolTransport(Vector(
        Future.successful(toolUseResponse("c1", "test_connection", testCall(insecure))), Future.successful(finalTextResponse("Done."))
      ))
      val result = awaitRight(f.service(transport).converse(history, "go on", user))
      verify(f.source, times(1)).testSql(any())
      results(result, "test_connection").head.isError shouldBe false
    }
  }

  "after a verify connection is refused for TLS" should {

    "return a non-error tool result with the curated message kept and an instruction to ask the user" in {
      val f = new Fixture
      when(f.source.testSql(any()))
        .thenReturn(Future.successful(Right(TestConnectionResponse(ok = false, error = Some(SqlTls.RefusedMessage)))))
      val result = f.run(notAsked, ("c1", "test_connection", testCall(None)))
      val r = results(result, "test_connection")
      r.head.isError shouldBe false
      val body = r.head.content.parseJson.asJsObject
      body.fields("ok") shouldBe JsBoolean(false)
      body.fields("error") shouldBe JsString(SqlTls.RefusedMessage)
      body.fields("assistantInstruction") shouldBe JsString(AssistantTlsConsent.AskUserInstruction)
      result.proposeValidationFailures shouldBe 0
    }

    "not add the instruction to an ordinary connection failure or a success" in {
      val f = new Fixture
      when(f.source.testSql(any())).thenReturn(Future.successful(Right(TestConnectionResponse(ok = false, error = Some("connection refused")))))
      val failed = f.run(notAsked, ("c1", "test_connection", testCall(None)))
      results(failed, "test_connection").head.content.parseJson.asJsObject.fields should not contain key("assistantInstruction")
      val ok = new Fixture().run(notAsked, ("c1", "test_connection", testCall(None)))
      results(ok, "test_connection").head.content.parseJson.asJsObject.fields should not contain key("assistantInstruction")
    }
  }
}
