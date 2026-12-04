package com.helio.api.routes.pipelines

import com.helio.testsupport.UserSeeding
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.api.routes.pipelines.PipelineRoutes
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.api.protocols.pipelines.{CreatePipelineTransactionalStepRequest, PipelineAnalyzeProposalResponse, PipelineProposal}
import com.helio.api.protocols.sources.{CsvSourceConfigPayload, StaticColumnPayload, StaticDataPayload}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.pipelines.PipelineService
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.JsonSchemaValidation
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration.DurationInt

/** Route-level coverage for `POST /pipelines/analyze-proposal` (HEL-381) — mirrors
 *  `PipelineAnalyzeRoutesSpec`'s embedded-Postgres integration-test convention.
 *  `PipelineService` has no standalone `*ServiceSpec`; `analyzeProposal` is tested
 *  entirely through this route-level spec. */
class PipelineAnalyzeProposalRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with PipelineAnalyzeProposalRoutesSupport {

  "POST /pipelines/analyze-proposal" should {

    "return the projected schema for a proposal referencing an existing, accessible sourceId, creating nothing (3.2)" in {
      cleanAll()
      val fields =
        """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false},
          | {"name":"amount","displayName":"Amount","dataType":"number","nullable":false}]""".stripMargin
      val dsId = seedDataSource(dummyUser.id.value, "orders-source", fields)
      val (beforeSources, beforePipelines, beforeSteps) = (dataSourceCount(), pipelineCount(), pipelineStepCount())

      val proposal = PipelineProposal(
        pipelineName       = "Orders pipeline",
        roots               = Vector(noInlineSource.copy(sourceId = Some(dsId))),
        steps = Vector(CreatePipelineTransactionalStepRequest(clientId = "s1", `type` = "select",
          config = JsObject("fields" -> JsArray(JsString("order_id")))
        ))
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeProposalResponse]
        resp.sourceSchemas.head.dataSourceName shouldBe "orders-source"
        resp.sourceSchemas.head.sourceSchema.map(_.name) should contain allOf ("order_id", "amount")
        resp.steps should have size 1
        resp.steps.head.`type` shouldBe "select"
        resp.steps.head.outputSchema.map(_.name) shouldBe Vector("order_id")
        resp.steps.head.validationError shouldBe None
      }

      dataSourceCount() shouldBe beforeSources
      pipelineCount() shouldBe beforePipelines
      pipelineStepCount() shouldBe beforeSteps
    }

    // HEL-412 (design.md Decision 3, boundary iv): a proposal step definition
    // carrying `enabled: false` is excluded exactly as a persisted disabled
    // step is — the response contains no entry for it, and later steps see
    // the schema as if it never ran.
    "excludes a proposal step definition carrying enabled: false" in {
      cleanAll()
      val fields =
        """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false},
          | {"name":"amount","displayName":"Amount","dataType":"number","nullable":false}]""".stripMargin
      val dsId = seedDataSource(dummyUser.id.value, "orders-source", fields)

      val proposal = PipelineProposal(
        pipelineName       = "Orders pipeline",
        roots               = Vector(noInlineSource.copy(sourceId = Some(dsId))),
        steps = Vector(
          CreatePipelineTransactionalStepRequest(clientId = "s2", `type`  = "select",
            config  = JsObject("fields" -> JsArray(JsString("order_id"))),
            enabled = Some(false)
          ),
          CreatePipelineTransactionalStepRequest(clientId = "s3", `type` = "select",
            config = JsObject("fields" -> JsArray(JsString("order_id"), JsString("amount")))
          )
        )
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeProposalResponse]
        // Only the enabled second step appears; its input schema is the full
        // source schema, proving the disabled first step never ran.
        resp.steps should have size 1
        resp.steps.head.inputSchema.map(_.name) should contain allOf ("order_id", "amount")
        resp.steps.head.outputSchema.map(_.name) should contain allOf ("order_id", "amount")
      }
    }

    "return the schema derived from an inline static source's declared columns, with no connector call (3.3)" in {
      cleanAll()
      val counter = new AtomicInteger(0)
      val proposal = PipelineProposal(
        pipelineName       = "Static pipeline",
        roots               = Vector(
noInlineSource.copy(
          `type` = Some("static"),
          name   = Some("Inline Static"),
          staticConfig = Some(StaticDataPayload(
            columns = Vector(StaticColumnPayload("id", "string"), StaticColumnPayload("count", "integer")),
            rows    = Vector.empty
          ))
        )
        ),
        steps               = Vector.empty
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routesWith(countingConnector(counter)) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeProposalResponse]
        resp.sourceSchemas.head.dataSourceName shouldBe "Inline Static"
        resp.sourceSchemas.head.sourceSchema.map(f => (f.name, f.`type`)) shouldBe Vector(("id", "string"), ("count", "integer"))
      }
      counter.get() shouldBe 0
    }

    "canonicalizes a non-canonical legacy column type (double/long/date) in an inline static source's schema (HEL-906 cycle 4)" in {
      cleanAll()
      val proposal = PipelineProposal(
        pipelineName       = "Static pipeline legacy types",
        roots               = Vector(
noInlineSource.copy(
          `type` = Some("static"),
          name   = Some("Inline Static Legacy"),
          staticConfig = Some(StaticDataPayload(
            columns = Vector(StaticColumnPayload("amount", "double"), StaticColumnPayload("id", "long"), StaticColumnPayload("createdAt", "date")),
            rows    = Vector.empty
          ))
        )
        ),
        steps               = Vector.empty
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routesWith(countingConnector(new AtomicInteger(0))) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeProposalResponse]
        resp.sourceSchemas.head.sourceSchema.map(f => (f.name, f.`type`)) shouldBe Vector(("amount", "float"), ("id", "integer"), ("createdAt", "timestamp"))
      }
    }

    "return the inferred schema for an inline sql source whose query is a SELECT (3.4)" in {
      cleanAll()
      val proposal = PipelineProposal(
        pipelineName       = "SQL pipeline",
        roots               = Vector(
noInlineSource.copy(
          `type`    = Some("sql"),
          name      = Some("Inline SQL"),
          sqlConfig = Some(sqlConfigPayload("SELECT 1 AS one, 'x' AS label"))
        )
        ),
        steps               = Vector.empty
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeProposalResponse]
        resp.sourceSchemas.head.dataSourceName shouldBe "Inline SQL"
        resp.sourceSchemas.head.sourceSchema.map(_.name) should contain theSameElementsAs Seq("one", "label")
      }
    }

    "reject an inline sql source with a DDL/DML query with 400, never invoking the connector (3.5)" in {
      cleanAll()
      val proposal = PipelineProposal(
        pipelineName       = "Bad SQL pipeline",
        // Deliberately paired with an unreachable port: if checkQuery were
        // skipped and the connector actually invoked, the result would still
        // be a BadGateway (502), not BadRequest (400) — mirrors
        // DataSourceRoutesSpec's checkQuery short-circuit test pattern.
        roots               = Vector(
noInlineSource.copy(
          `type`    = Some("sql"),
          sqlConfig = Some(sqlConfigPayload(query = "DROP TABLE users", port = 1))
        )
        ),
        steps               = Vector.empty
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "reject an inline csv source with 400 and a clear message (3.6)" in {
      cleanAll()
      val proposal = PipelineProposal(
        pipelineName       = "CSV pipeline",
        roots               = Vector(
noInlineSource.copy(
          `type`    = Some("csv"),
          csvConfig = Some(CsvSourceConfigPayload(path = "uploads/some-file.csv"))
        )
        ),
        steps               = Vector.empty
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message.toLowerCase should include("csv")
      }
    }

    // HEL-1480 (coverage gap found by HEL-1463's mutation run): an inline `static` source with no
    // `config` object decodes to `staticConfig = None` and must be refused with the curated 400.
    "reject an inline static source that carries no config with 400 and the curated message (HEL-1480)" in {
      cleanAll()
      val proposal = PipelineProposal(
        pipelineName = "Static without config",
        roots        = Vector(noInlineSource.copy(`type` = Some("static"), name = Some("No Config"))),
        steps        = Vector.empty
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message shouldBe "inline 'static' source requires a 'config' object"
      }
    }

    "surface a per-step validationError (not a 500) for a step with an invalid config (3.7)" in {
      cleanAll()
      val proposal = PipelineProposal(
        pipelineName       = "Bad step pipeline",
        roots               = Vector(
noInlineSource.copy(
          `type` = Some("static"),
          staticConfig = Some(StaticDataPayload(columns = Vector(StaticColumnPayload("id", "string")), rows = Vector.empty))
        )
        ),
        // Missing "expression"/"type" -- inferCompute's try/catch flags a
        // per-step validationError instead of throwing.
        steps = Vector(CreatePipelineTransactionalStepRequest(clientId = "s4", `type` = "compute", config = JsObject("column" -> JsString("total"))))
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeProposalResponse]
        resp.steps should have size 1
        resp.steps.head.validationError shouldBe defined
        // identity fallback: output schema == input schema when a step fails
        resp.steps.head.outputSchema shouldBe resp.steps.head.inputSchema
      }
    }

    "reject a proposal step whose type is not a registered PipelineStepKind with 400, never a 500 (evaluation-1.md CR1)" in {
      cleanAll()
      val proposal = PipelineProposal(
        pipelineName       = "Unknown step pipeline",
        roots               = Vector(
noInlineSource.copy(
          `type` = Some("static"),
          staticConfig = Some(StaticDataPayload(columns = Vector(StaticColumnPayload("id", "string")), rows = Vector.empty))
        )
        ),
        // "sql.pipeline-proposal.schema.json" deliberately leaves step `type` unconstrained
        // (checked at apply time, not by the schema) -- an unregistered kind is a
        // proven-reachable dry-analyze input, not a hypothetical one.
        steps = Vector(CreatePipelineTransactionalStepRequest(clientId = "s5", `type` = "not-a-real-step-kind", config = JsObject()))
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("not-a-real-step-kind")
      }
    }
  }
}
