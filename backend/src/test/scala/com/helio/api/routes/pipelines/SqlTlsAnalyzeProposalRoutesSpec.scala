package com.helio.api.routes.pipelines

import com.helio.api.JsonProtocols
import com.helio.api.protocols.pipelines.PipelineProposal
import com.helio.domain.connectors.{FakePgTlsServer, SqlTls}
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-1864 D4: `POST /pipelines/analyze-proposal` with an inline `verify` SQL root whose server offers no TLS answers `422` with the exact
 *  curated `SqlTls.RefusedMessage` (the connector-failure surfaces reach it through `SourceReadLimits.isLimitError`). */
class SqlTlsAnalyzeProposalRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with PipelineAnalyzeProposalRoutesSupport {

  private val fake = new FakePgTlsServer(None)
  override def afterAll(): Unit = { fake.close(); super.afterAll() }

  "POST /pipelines/analyze-proposal" should {
    "answer 422 with the exact refusal message for a verify inline SQL root against a server with no TLS" in {
      cleanAll()
      val verify = sqlConfigPayload("SELECT 1 AS one", fake.port).copy(tlsMode = Some(JsString("verify")))
      val proposal = PipelineProposal(
        pipelineName = "TLS pipeline",
        roots        = Vector(noInlineSource.copy(`type` = Some("sql"), name = Some("Inline SQL"), sqlConfig = Some(verify))),
        steps        = Vector.empty
      )
      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String].parseJson.asJsObject.fields("message") shouldBe JsString(SqlTls.RefusedMessage)
      }
    }
  }
}
