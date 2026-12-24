package com.helio.api.routes.pipelines

import com.helio.api.protocols.pipelines.{PipelineContextAnalyzeItem, PipelineContextAnalyzeResponse, PipelineProposal}
import com.helio.domain.{CastConfig, ComputeConfig, RenameConfig, SelectConfig}
import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineStepId, UserId}
import com.helio.domain.steps.LimitConfig
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.pipelines.{PipelineNodeReads, PipelineService}
import com.helio.testsupport.{AnalysisResponses, TestSchemaUnits}
import org.apache.pekko.http.scaladsl.model.{HttpEntity, HttpRequest, StatusCodes}
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-2239 D4 (task 3.4): the four streamed analysis bodies against the unstreamed formats. The expected text is the real response format writing the
 *  WHOLE response value, lists and all; the route writes the same bytes from markers and vectors, with a content length. The names carry characters that
 *  need escaping, and the drift has added, removed and retyped columns. */
class WideSchemaAnalysisBodySpec extends PipelineApplyProposalSpecBase with WideSchemaReadFixture {

  override protected val userId = "00000000-0000-0000-0000-00000000239b"

  private lazy val service = {
    val sources = new DataSourceRepository(systemDb)(system.dispatcher)
    new PipelineService(
      new PipelineRepository(systemDb, sources)(system.dispatcher),
      new PipelineStepRepository(systemDb)(system.dispatcher),
      sources,
      outputRepo = new OutputRepository(systemDb)(system.dispatcher)
    )(system.dispatcher)
  }

  private def me = AuthenticatedUser(UserId(userId))

  private var source   = ""
  private var pipeline = ""
  private var stepIds  = Vector.empty[String]

  override def beforeAll(): Unit = {
    super.beforeAll()
    source = seedStoredSchemaSource("bytes-source", 40)
    await(systemDb.withSystemContext(
      sqlu"""UPDATE data_sources SET inferred_schema = inferred_schema || $Awkward::jsonb WHERE id = $source"""
    ))
    val (id, steps) = seedChain(userId, "bytes pipe \"q\" é", source, Vector(
      "limit"   -> LimitConfig(10),
      "rename"  -> RenameConfig(Map("sleeper_f0000001" -> "renamed \"one\" \\ é")),
      "cast"    -> CastConfig(Map("sleeper_f0000002" -> "string")),
      "compute" -> ComputeConfig("computed", "sleeper_f0000003 + 1", Some("integer")),
      "select"  -> SelectConfig(Vector("computed", "plain é"))
    ))
    pipeline = id
    stepIds = steps
    setBaseline(pipeline, """[{"name":"removed \"x\"","type":"string"},{"name":"sleeper_f0000004","type":"string"},{"name":"sleeper_f0000005","type":"integer"}]""")
  }

  private val Awkward =
    """[{"name":"quote \" and \\ and ünï ✓ 😀","type":"boolean"},{"name":"plain é","type":"timestamp","nullable":true},{"name":"line\nbreak\ttab","type":"float"}]"""

  private def body(request: HttpRequest): (String, Boolean) =
    request.addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
      withClue(responseAs[String].take(500))(status shouldBe StatusCodes.OK)
      val lengthKnown = response.entity match {
        case _: HttpEntity.Default | _: HttpEntity.Strict => true
        case _                                            => false
      }
      (responseAs[String], lengthKnown)
    }

  "the streamed analysis bodies" should {
    "equal the full analyze response written whole, drift included" in {
      val expected = await(service.analyze(PipelineId(pipeline), me, TestSchemaUnits.unit())).map(AnalysisResponses.full).fold(e => fail(e.message), identity)
      expected.sourceSchemaDrift.map(d => (d.addedColumns.size, d.removedColumns.size, d.typeChangedColumns.size)) shouldBe Some((41, 1, 1))
      body(Get(s"/api/pipelines/$pipeline/analyze")) shouldBe ((pipelineAnalyzeResponseFormat.write(expected).compactPrint, true))
    }

    "equal the analyze-proposal response written whole" in {
      val proposalJson =
        s"""{"pipelineName":"p","roots":[{"sourceId":"$source","clientId":"r0"},{"type":"static","clientId":"r1","name":"inline","config":{"columns":[{"name":"i","type":"string"}],"rows":[]}}],
           |"steps":[{"clientId":"s1","type":"limit","rootClientId":"r0","config":{"count":1}}],"outputs":[]}""".stripMargin
      val expected = await(service.analyzeProposal(proposalJson.parseJson.convertTo[PipelineProposal], me, TestSchemaUnits.unit()))
        .map(AnalysisResponses.proposal).fold(e => fail(e.message), identity)
      body(Post("/api/pipelines/analyze-proposal", json(proposalJson))) shouldBe ((pipelineAnalyzeProposalResponseFormat.write(expected).compactPrint, true))
    }

    "equal the context-analyze response written whole" in {
      val items = await(service.contextAnalyzeForOwner(me, TestSchemaUnits.unit())).fold(e => fail(e.message), identity)
      val expected = PipelineContextAnalyzeResponse(items.map(i => PipelineContextAnalyzeItem(i.id, i.steps.map(i.describe), i.warnings)))
      body(Get("/api/pipelines/context-analyze")) shouldBe ((pipelineContextAnalyzeResponseFormat.write(expected).compactPrint, true))
    }

    "equal the capabilities response the pure rule builds, at the source and at a step" in {
      Seq(None, Some(stepIds(3))).foreach { step =>
        val node = await(service.capabilitiesAtNode(PipelineId(pipeline), step.map(PipelineStepId(_)), me, TestSchemaUnits.unit())).fold(e => fail(e.message), identity)
        node.columns.size should be >= 43
        val expected = PipelineNodeReads.buildNodeCapabilities(node.stepId, node.columns)
        val query    = step.fold("")(s => s"?stepId=$s")
        body(Get(s"/api/pipelines/$pipeline/capabilities$query")) shouldBe ((nodeCapabilitiesResponseFormat.write(expected).compactPrint, true))
      }
    }
  }
}
