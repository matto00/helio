package com.helio.api.routes.pipelines

import com.helio.testsupport.UserSeeding
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.api.routes.pipelines.PipelineRoutes
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.JsonProtocols
import com.helio.api.protocols.pipelines.{CreatePipelineTransactionalOutputRequest, CreatePipelineTransactionalStepRequest, OutputAnalyzeResponse, PipelineAnalyzeProposalResponse, PipelineProposal, RootSourceSchemaResponse, SchemaFieldResponse, SelectAnalyzeStepResponse}
import com.helio.api.protocols.sources.{StaticColumnPayload, StaticDataPayload}
import com.helio.domain.model.UserId
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.{CastConfig, SelectConfig, StepConfigTypeMismatch}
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

/** HEL-1977: proposal validation, per-step errors, Output fieldMapping grounding and the response-format schema (same subjects as the original [[PipelineAnalyzeProposalRoutesSpec]]); shared setup in [[PipelineAnalyzeProposalRoutesSupport]]. */
class PipelineAnalyzeProposalRoutesValidationSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with PipelineAnalyzeProposalRoutesSupport {

  "POST /pipelines/analyze-proposal" should {

    "reject a structurally invalid proposal (missing a required top-level field) with 400 (3.8)" in {
      val body = JsObject(
        "roots" -> JsArray(JsObject("sourceId" -> JsString("nonexistent"))),
        "steps"  -> JsArray()
        // "pipelineName" is omitted -- required per the reader.
      )
      Post("/pipelines/analyze-proposal", HttpEntity(ContentTypes.`application/json`, body.compactPrint)) ~> Route.seal(routes) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "return 404 for a sourceId owned by a different user, leaking no schema (3.9)" in {
      cleanAll()
      val otherUserId = UUID.randomUUID().toString
      UserSeeding.seedUsers(db, UserId(otherUserId)) // HEL-1347: owner_id is a real FK to users
      val fields = """[{"name":"secret_field","displayName":"Secret","dataType":"string","nullable":false}]"""
      val dsId = seedDataSource(otherUserId, "other-user-source", fields)

      val proposal = PipelineProposal(
        pipelineName       = "Nosy pipeline",
        roots               = Vector(noInlineSource.copy(sourceId = Some(dsId))),
        steps               = Vector.empty
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[String] should not include "secret_field"
      }
    }

    "return 400 (not 500) when an inline sql source's type is recognized but its config is entirely absent (3.10)" in {
      val body = """{"pipelineName":"X","roots":[{"type":"sql"}],"steps":[]}"""
      Post("/pipelines/analyze-proposal", HttpEntity(ContentTypes.`application/json`, body)) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "resolve via the existing-source branch when both sourceId and an inline type/config are present (3.12)" in {
      cleanAll()
      val fields = """[{"name":"real_field","displayName":"Real","dataType":"string","nullable":false}]"""
      val dsId = seedDataSource(dummyUser.id.value, "existing-source", fields)

      val proposal = PipelineProposal(
        pipelineName       = "Precedence pipeline",
        roots               = Vector(
noInlineSource.copy(
          sourceId = Some(dsId),
          `type`   = Some("static"),
          name     = Some("Ignored inline name"),
          staticConfig = Some(StaticDataPayload(columns = Vector(StaticColumnPayload("bogus_field", "string")), rows = Vector.empty))
        )
        ),
        steps               = Vector.empty
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeProposalResponse]
        resp.sourceSchemas.head.dataSourceName shouldBe "existing-source"
        resp.sourceSchemas.head.sourceSchema.map(_.name) shouldBe Vector("real_field")
      }
    }

    // HEL-860 task 2.1/AC7: the raw-config-string contract (HEL-859 Decision
    // 7) holds on THIS surface — PipelineService.analyzeProposal passes
    // req.config.compactPrint straight through, never round-tripped, so a
    // list-shaped `casts` that CastConfig.decode would reduce to Map.empty
    // reaches inferCast intact and surfaces as a validationError.
    "surface a validationError for a proposal cast step with a list-shaped casts config that CastConfig.decode reduces to Map.empty (AC7)" in {
      cleanAll()
      val rawCasts = """[{"field":"amount","to":"double"}]"""
      // HEL-814 task 2.7 — PROOF that D1 took effect. This assertion used to
      // read `CastConfig.decode(...).casts shouldBe empty`, confirming the
      // premise that the typed decoder silently DROPS this shape. Under D1 a
      // present key of the wrong JSON type no longer drops — it raises, and
      // the message names the offending key and the shape it expected, so
      // this now confirms the opposite premise: the decoder can no longer
      // produce the degraded empty map at all.
      //
      // The surrounding assertions below are unchanged and still hold: the
      // PROPOSAL analyze surface is driven from the caller-supplied RAW
      // config text, never a decoded typed config, so it still reports the
      // offending key as a validationError rather than failing opaquely.
      // That contrast — decoder raises, proposal analyze still reports — is
      // exactly the "reports a key the typed decoder would discard" property
      // the shipped spec requires of this surface.
      val decodeFailure = intercept[StepConfigTypeMismatch] {
        CastConfig.decode(s"""{"casts":$rawCasts}""")
      }
      decodeFailure.getMessage should include("casts")

      val proposal = PipelineProposal(
        pipelineName       = "Cast pipeline",
        roots               = Vector(
noInlineSource.copy(
          `type` = Some("static"),
          staticConfig = Some(StaticDataPayload(columns = Vector(StaticColumnPayload("amount", "string")), rows = Vector.empty))
        )
        ),
        steps = Vector(CreatePipelineTransactionalStepRequest(clientId = "s6", `type` = "cast",
          config = s"""{"casts":$rawCasts}""".parseJson.asJsObject
        ))
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeProposalResponse]
        resp.steps should have size 1
        resp.steps.head.validationError shouldBe defined
        // HEL-814: the message is now the SPECIFIC one — it names the
        // offending key and describes the shape that key expects — where it
        // used to be the generic "cast config error" the downstream
        // `parseConfig` catch produced. The shipped requirement asks this
        // surface to report "the offending key"; it now literally does.
        // Asserted on content, not merely on `defined`, so a future change
        // that reports SOME error for a different reason cannot pass this.
        resp.steps.head.validationError.get should include("casts")
        resp.steps.head.validationError.get should include("must be an object mapping field name to type name")
      }
    }

    // HEL-914 task 6b.4a — the requirement this ticket found missing entirely: dry analysis must
    // ground each proposed Output's fieldMapping at its OWN target node, not the pipeline trunk.
    "reports a proposed Output's fieldMapping as invalid at its target tail node even though the field is present at the trunk" in {
      cleanAll()
      val proposal = PipelineProposal(
        pipelineName = "Grounded output pipeline",
        roots = Vector(
          noInlineSource.copy(
            `type` = Some("static"),
            staticConfig = Some(StaticDataPayload(
              columns = Vector(StaticColumnPayload("order_id", "string"), StaticColumnPayload("amount", "string")),
              rows    = Vector.empty
            ))
          )
        ),
        // `select` keeps only order_id -- "amount" exists at the trunk (the root's own schema)
        // but not at this step's own output.
        steps = Vector(CreatePipelineTransactionalStepRequest(
          clientId = "s1", `type` = "select",
          config   = JsObject("fields" -> JsArray(JsString("order_id")))
        )),
        outputs = Vector(CreatePipelineTransactionalOutputRequest(
          nodeStepClientId = Some("s1"),
          kind             = "metric",
          name             = "Amount metric",
          config           = Some(JsObject("fieldMapping" -> JsObject("value" -> JsString("amount"))))
        ))
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeProposalResponse]
        resp.outputs should have size 1
        resp.outputs.head.name shouldBe "Amount metric"
        resp.outputs.head.validationError shouldBe defined
        resp.outputs.head.validationError.get should include("amount")
      }
    }

    "grounds a rejoin-node Output's fieldMapping against both incoming lanes, not the parent lane alone" in {
      cleanAll()
      val proposal = PipelineProposal(
        pipelineName = "Rejoin output pipeline",
        roots = Vector(
          noInlineSource.copy(
            `type` = Some("static"),
            staticConfig = Some(StaticDataPayload(
              columns = Vector(StaticColumnPayload("order_id", "string"), StaticColumnPayload("amount", "string")),
              rows    = Vector.empty
            ))
          )
        ),
        steps = Vector(
          // Primary lane: s1 keeps only order_id.
          CreatePipelineTransactionalStepRequest(
            clientId = "s1", `type` = "select",
            config   = JsObject("fields" -> JsArray(JsString("order_id")))
          ),
          // Sibling lane, off the ROOT (not off s1 -- s1 already dropped "amount"): s2 keeps
          // only amount, projected from the root's own raw schema.
          CreatePipelineTransactionalStepRequest(
            clientId = "s2", `type` = "select",
            config   = JsObject("fields" -> JsArray(JsString("amount")))
          ),
          // Rejoin: s3 joins s1's lane with s2's lane via a lane-kind secondaryInput -- its
          // OWN output schema carries columns from BOTH lanes (order_id AND amount), unlike
          // either lane alone.
          CreatePipelineTransactionalStepRequest(
            clientId = "s3", `type` = "join", parentStepId = Some("s1"),
            config   = JsObject(
              "joinKey"  -> JsString("order_id"),
              "joinType" -> JsString("inner"),
              "secondaryInput" -> JsObject("kind" -> JsString("lane"), "stepId" -> JsString("s2"))
            )
          )
        ),
        outputs = Vector(CreatePipelineTransactionalOutputRequest(
          nodeStepClientId = Some("s3"),
          kind             = "metric",
          name             = "Rejoined amount",
          config           = Some(JsObject("fieldMapping" -> JsObject("value" -> JsString("amount"))))
        ))
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeProposalResponse]
        resp.outputs should have size 1
        // valid: "amount" is contributed by the join's second (lane) input, not s1's own lane.
        resp.outputs.head.validationError shouldBe None
      }
    }

    "reports a proposed Output's fieldMapping as invalid when it maps a field from a sibling lane never rejoined" in {
      cleanAll()
      val proposal = PipelineProposal(
        pipelineName = "Never-rejoined output pipeline",
        roots = Vector(
          noInlineSource.copy(
            `type` = Some("static"),
            staticConfig = Some(StaticDataPayload(
              columns = Vector(StaticColumnPayload("order_id", "string"), StaticColumnPayload("amount", "string")),
              rows    = Vector.empty
            ))
          )
        ),
        steps = Vector(
          CreatePipelineTransactionalStepRequest(
            clientId = "s1", `type` = "select",
            config   = JsObject("fields" -> JsArray(JsString("order_id")))
          ),
          // Sibling lane off s1, never consumed by a rejoin.
          CreatePipelineTransactionalStepRequest(
            clientId = "s2", `type` = "select", parentStepId = Some("s1"),
            config   = JsObject("fields" -> JsArray(JsString("amount")))
          )
        ),
        // Attached to s1's own terminal node -- "amount" only ever exists in s2's sibling lane.
        outputs = Vector(CreatePipelineTransactionalOutputRequest(
          nodeStepClientId = Some("s1"),
          kind             = "metric",
          name             = "Cross-lane metric",
          config           = Some(JsObject("fieldMapping" -> JsObject("value" -> JsString("amount"))))
        ))
      )

      Post("/pipelines/analyze-proposal", proposal) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeProposalResponse]
        resp.outputs should have size 1
        resp.outputs.head.validationError shouldBe defined
        resp.outputs.head.validationError.get should include("amount")
      }
    }
  }

  "pipelineAnalyzeProposalResponseFormat output" should {
    "validate cleanly against schemas/pipelines/pipeline-analyze-proposal-response.schema.json (3.11)" in {
      val response = PipelineAnalyzeProposalResponse(
        sourceSchemas = Vector(RootSourceSchemaResponse("0", "Orders", Vector(SchemaFieldResponse("order_id", "string")))),
        steps = Vector(SelectAnalyzeStepResponse(
          id              = "step-0",
          position        = 0,
          config          = SelectConfig(Vector("order_id")),
          inputSchema     = Vector(SchemaFieldResponse("order_id", "string")),
          outputSchema    = Vector(SchemaFieldResponse("order_id", "string")),
          validationError = None
        )),
        outputs = Vector(OutputAnalyzeResponse("Orders table", "table", None))
      )

      val schema = JsonSchemaValidation.compile("pipelines/pipeline-analyze-proposal-response.schema.json")
      val errors = JsonSchemaValidation.validationErrors(schema, response.toJson.compactPrint)
      errors shouldBe empty
    }
  }
}
