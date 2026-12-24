package com.helio.api.routes.pipelines

import com.helio.api.routes.{AnalysisShells, SchemaResponse, ServiceResponse}
import com.helio.api.routes.SchemaHold.schemaHold
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.{CreatePipelineRequest, ErrorResponse, JsonProtocols, UpdatePipelineRequest}
import com.helio.api.protocols.IdParsing.PipelineIdSegment
import com.helio.api.protocols.pipelines.{CreatePipelineRootRequest, PipelineProposal, ValidateExpressionRequest}
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.model.{AuthenticatedUser, PipelineRootId, PipelineStepId}
import com.helio.services.pipelines.PipelineService
import com.helio.services.pipelines.draft.DraftSaveService

import scala.concurrent.ExecutionContext

/** Thin HTTP shell for `/api/pipelines`. All logic in [[PipelineService]]. */
class PipelineRoutes(
    pipelineService: PipelineService,
    user:            AuthenticatedUser,
    // HEL-1629: serves the single-pipeline GET with its `fingerprint` (and `?definition=true`); None keeps the plain read.
    draftSave:       Option[DraftSaveService] = None,
    // HEL-2215 D3: where these routes get their work-scoped schema unit (production: the shared rows pool); a spec injects its own.
    schemaUnits:     SchemaUnits = SchemaUnits.production
)(implicit ec: ExecutionContext)
    extends JsonProtocols {

  val routes: Route =
    pathPrefix("pipelines") {
      concat(
        pathEndOrSingleSlash {
          concat(
            get {
              parameters("tag".optional, "include".optional) { (tag, include) =>
                // HEL-2077: `include=shared` opts in to the named-grant pipelines; absent is the owner-only list.
                if (include.exists(_ != "shared"))
                  complete(StatusCodes.BadRequest, ErrorResponse("include must be 'shared'"))
                else
                  onSuccess(pipelineService.listForCaller(user, tag, includeShared = include.isDefined))(summaries => complete(StatusCodes.OK, summaries))
              }
            },
            post {
              entity(as[CreatePipelineRequest]) { req =>
                ServiceResponse.run(schemaUnits.scoped(user.id.value)(unit => pipelineService.create(req, user, unit))) { summary =>
                  StatusCodes.Created -> summary
                }
              }
            }
          )
        },
        // HEL-381: registered BEFORE the PipelineIdSegment branches below —
        // PipelineIdSegment is an unconstrained Segment matcher (design.md D5)
        // that would otherwise swallow the literal "analyze-proposal" segment
        // as a bogus pipeline id.
        path("analyze-proposal") {
          post {
            entity(as[PipelineProposal]) { proposal =>
              // HEL-2239 D4: the column lists stay claimed until the body is written.
              schemaHold(schemaUnits, user.id.value) { unit =>
                ServiceResponse.run(pipelineService.analyzeProposal(proposal, user, unit))(a => SchemaResponse(StatusCodes.OK, AnalysisShells.proposal(a)))
              }
            }
          }
        },
        // HEL-914 task 6.4: `?concise=true` is opt-in -- absent/false is BYTE-IDENTICAL to the
        // pre-existing full response (design.md D6).
        // HEL-505 (design.md Decision 5, C5): deliberately NOT wrapped with a tighter rate limit,
        // unlike SourcePreviewRoutes/DataSourcePreviewRoutes -- HEL-1092 established that `analyze`
        // walks the pipeline DAG symbolically without reading rows, so it is not actually
        // expensive; owner-approved deviation from HEL-505's literal ticket text. Do not "fix"
        // this as a missed AC.
        path(PipelineIdSegment / "analyze") { pipelineId =>
          get {
            parameter("concise".as[Boolean].?) {
              case Some(true) => ServiceResponse.run(pipelineService.analyzeConcise(pipelineId, user))(identity)
              case _ =>
                schemaHold(schemaUnits, user.id.value) { unit =>
                  ServiceResponse.run(pipelineService.analyze(pipelineId, user, unit))(a => SchemaResponse(StatusCodes.OK, AnalysisShells.full(a)))
                }
            }
          }
        },
        // HEL-906 task 3.4: `stepId` absent means the pipeline's raw source (mirrors
        // `NodeRef.stepId = None`).
        path(PipelineIdSegment / "capabilities") { pipelineId =>
          get {
            parameter("stepId".optional) { stepId =>
              schemaHold(schemaUnits, user.id.value) { unit =>
                ServiceResponse.run(pipelineService.capabilitiesAtNode(pipelineId, stepId.map(PipelineStepId(_)), user, unit))(node =>
                  SchemaResponse(StatusCodes.OK, AnalysisShells.capabilities(node))
                )
              }
            }
          }
        },
        // HEL-906 cycle 7: `stepId` absent means the pipeline's raw source, exactly like
        // `capabilities` above (same node-resolution machinery under the hood).
        path(PipelineIdSegment / "validate-expression") { pipelineId =>
          post {
            parameter("stepId".optional) { stepId =>
              entity(as[ValidateExpressionRequest]) { req =>
                ServiceResponse.run(pipelineService.validateExpression(pipelineId, stepId.map(PipelineStepId(_)), req.expression, user))(identity)
              }
            }
          }
        },
        // HEL-913 task 7.4: roots CRUD (R6 -- same element shape as `roots[]` at create time).
        // Registered BEFORE the bare PipelineIdSegment branch below for the same reason as
        // "analyze-proposal" above -- PipelineIdSegment / "roots" would otherwise be swallowed
        // by the unconstrained single-segment PipelineIdSegment matcher if ordering were reversed
        // (it is not, since this is nested one level deeper, but kept adjacent to the other
        // pipeline-scoped sub-routes for readability).
        path(PipelineIdSegment / "roots") { pipelineId =>
          post {
            entity(as[CreatePipelineRootRequest]) { req =>
              ServiceResponse.run(schemaUnits.scoped(user.id.value)(unit => pipelineService.addRoot(pipelineId, req, user, unit))) { root =>
                StatusCodes.Created -> root
              }
            }
          }
        },
        path(PipelineIdSegment / "roots" / Segment) { (pipelineId, rootIdStr) =>
          delete {
            ServiceResponse.run(pipelineService.removeRoot(pipelineId, PipelineRootId(rootIdStr), user))(identity)
          }
        },
        path(PipelineIdSegment) { pipelineId =>
          concat(
            get {
              draftSave match {
                case Some(svc) =>
                  parameter("definition".as[Boolean].?) { definition =>
                    ServiceResponse.run(svc.read(pipelineId, user, definition.contains(true)))(identity)
                  }
                case None => ServiceResponse.run(pipelineService.findSummaryById(pipelineId, user))(identity)
              }
            },
            patch {
              entity(as[UpdatePipelineRequest]) { req =>
                ServiceResponse.run(pipelineService.updateName(pipelineId, req, user))(identity)
              }
            },
            delete {
              ServiceResponse.runNoContent(pipelineService.delete(pipelineId, user))
            }
          )
        }
      )
    }
}
