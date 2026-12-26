package com.helio.api.routes.panels

import com.helio.api.http.DatasetBody
import com.helio.api.routes.ServiceResponse
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.{Multipart, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import org.apache.pekko.stream.scaladsl.Sink
import com.helio.api._
import com.helio.api.protocols.IdParsing.PanelIdSegment
import com.helio.api.protocols.panels.{DashboardLayoutEcho, PanelResponse, FieldValidationError, FieldValidationErrorResponse, FormSchemaResponse, FormSubmitRequest, FormSubmitResponse}
import com.helio.api.protocols.sources.DatasetFieldResponse
import com.helio.domain.engine.RequestNameLimits
import com.helio.domain.model._
import com.helio.domain.panels.GroupPanel
import com.helio.services.FormSubmitError
import com.helio.services.panels.{FormSubmitResult, PanelService, PlacedLayouts}
import spray.json._

import scala.concurrent.{ExecutionContextExecutor, Future}
import scala.concurrent.duration.DurationInt
import scala.util.Try

/** Thin HTTP shell for `/api/panels`. All validation, ACL, and patch
 *  composition lives in [[com.helio.services.PanelService]] (which absorbed
 *  the prior `PanelPatchService`). */
final class PanelRoutes(
    panelService: PanelService,
    user: AuthenticatedUser
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val executionContext: ExecutionContextExecutor = system.executionContext
  private implicit val mat: Materializer                         = SystemMaterializer(system).materializer

  /** HEL-1087 design.md D5: route-local completion for `submitForm` — NOT `ServiceResponse.run`,
   *  whose `completeError` hardcodes the generic `ErrorResponse` and has no way to thread
   *  `fieldErrors` through it (`DashboardAuthoringRoutes.completeAuthoring` is the precedent for
   *  this exact shape). Reuses `ServiceResponse.statusCodeFor` so the status-code mapping is never
   *  duplicated — only the response BODY shape diverges, and only when `fieldErrors` is
   *  non-empty; every other failure (403/404/non-form-400) renders the same bare
   *  `ErrorResponse(message)` every other route already emits. */
  private def completeSubmit(result: Future[Either[FormSubmitError, FormSubmitResult]]): Route =
    onSuccess(result) {
      case Right(r) => complete(if (r.replayed) StatusCodes.OK else StatusCodes.Created, FormSubmitResponse.fromDomain(r))
      case Left(FormSubmitError(err, fieldErrors, _)) if fieldErrors.nonEmpty =>
        complete(
          ServiceResponse.statusCodeFor(err),
          FieldValidationErrorResponse(err.message, fieldErrors.map(e => FieldValidationError(e.field, e.reason)))
        )
      case Left(FormSubmitError(err, _, _)) =>
        complete(ServiceResponse.statusCodeFor(err), ErrorResponse(err.message))
    }

  /** A created or duplicated panel with the layout item the server stored for it in every breakpoint,
   *  so the client adopts the server's placement instead of deriving its own (HEL-1260). */
  private def placedResponse(panel: Panel, placed: PlacedLayouts): PanelResponse = {
    def wire(item: DashboardLayoutItem) = PanelLayoutResponse(x = item.x, y = item.y, w = item.w, h = item.h)
    PanelResponse.fromDomain(
      panel,
      layout  = Some(wire(placed.lg)),
      layouts = Some(PanelLayoutsResponse(wire(placed.lg), wire(placed.md), wire(placed.sm), wire(placed.xs)))
    ).copy(layoutVersion = placed.layoutVersion)
  }

  /** HEL-2028: a group write's response carries the hero warning and, when members left or joined the grid, the layout stored. */
  private def groupAdditions(response: PanelResponse, panel: Panel, layout: Option[(DashboardLayout, Long)]): PanelResponse = {
    val warnings = panel match {
      case g: GroupPanel => Some(GroupPanel.warnings(g.config)).filter(_.nonEmpty)
      case _             => None
    }
    response.copy(warnings = warnings, dashboardLayout = layout.map { case (l, v) => DashboardLayoutEcho.of(l, v) })
  }

  val routes: Route =
    pathPrefix("panels") {
      concat(
        path("updateBatch") {
          post {
            entity(as[UpdatePanelsBatchRequest]) { request =>
              ServiceResponse.run(panelService.batchUpdate(request.panels, user)) { updated =>
                UpdatePanelsBatchResponse(updated.map(p => PanelResponse.fromDomain(p)))
              }
            }
          }
        },
        // HEL-370: placed before `pathEndOrSingleSlash`/`path(PanelIdSegment)`,
        // mirroring `updateBatch`'s placement above — a literal "batch" segment
        // must never be shadowed by the `PanelIdSegment` matcher.
        path("batch") {
          post {
            entity(as[CreatePanelsBatchRequest]) { request =>
              ServiceResponse.run(panelService.batchCreate(request, user)) { created =>
                StatusCodes.Created -> CreatePanelsBatchResponse(
                  // The batch is one placement transaction, so every item carries the same version; the
                  // items do not repeat it (HEL-1525 D2).
                  created.map { case (p, placed) => placedResponse(p, placed).copy(layoutVersion = None) },
                  created.headOption.flatMap(_._2.layoutVersion)
                )
              }
            }
          }
        },
        pathEndOrSingleSlash {
          post {
            entity(as[CreatePanelRequest]) { request =>
              ServiceResponse.run(panelService.create(request, user)) { case (created, placed) =>
                StatusCodes.Created -> groupAdditions(
                  placedResponse(created, placed),
                  created,
                  placed.dashboardLayout.zip(placed.layoutVersion).headOption
                )
              }
            }
          }
        },
        path(PanelIdSegment) { panelId =>
          concat(
            delete {
              ServiceResponse.runNoContent(panelService.delete(panelId, user))
            },
            patch {
              entity(as[UpdatePanelRequest]) { request =>
                ServiceResponse.run(panelService.updateWithLayout(panelId, request, user)) { case (p, stored) =>
                  groupAdditions(PanelResponse.fromDomain(p), p, stored.map(s => (s.layout, s.layoutVersion)))
                }
              }
            }
          )
        },
        // `GET /api/panels/:id/query` removed outright (HEL-904 task 4.1) —
        // HEL-292 panel-level aggregation and this route are retired, not
        // carried over to Outputs (design.md line 195).
        path(PanelIdSegment / "duplicate") { panelId =>
          post {
            ServiceResponse.run(panelService.duplicate(panelId, user)) { case (panel, placed) =>
              StatusCodes.Created -> placedResponse(panel, placed)
            }
          }
        },
        // HEL-1087: `POST /api/panels/:id/submit` — a `form` panel's submit path. Placed
        // alongside `duplicate`, using the same `PanelIdSegment / "<segment>"` shape. HEL-1086
        // design.md D1: `concat` of the pre-existing JSON branch and a new multipart branch —
        // Pekko HTTP's per-branch unmarshaller rejects on content-type mismatch and falls through
        // to the next branch (the same mechanism `DataSourceRoutes.createMultipartUploadRoute`
        // relies on), so no explicit `Content-Type` header switch is needed here.
        path(PanelIdSegment / "submit") { panelId =>
          post {
            concat(
              entity(DatasetBody.of[FormSubmitRequest]) { request =>
                completeSubmit(panelService.submitForm(panelId, request.values.fields, user, submitKey = request.submitKey))
              },
              submitFormMultipartRoute(panelId)
            )
          }
        },
        // HEL-1784: the declarations of the fields a form binds, for the dashboard's owner and editors. A user
        // who is not the form's owner cannot read the dataset's own schema route, so the form loads it here.
        path(PanelIdSegment / "form-schema") { panelId =>
          get {
            ServiceResponse.run(panelService.formSchema(panelId, user)) { declaration =>
              FormSchemaResponse(declaration.map(DatasetFieldResponse.fromDomain))
            }
          }
        }
      )
    }

  /** HEL-1086 design.md D1: collects a multipart `POST .../submit` body's parts once (a live
   *  request's multipart entity can only be materialized once, mirroring
   *  `DataSourceRoutes.createMultipartUploadRoute`'s own comment) into a `values` JSON part (the
   *  same wire shape the JSON branch above accepts) plus zero-or-more named file parts, then
   *  delegates to `PanelService.submitForm`'s file-attached path. */
  private def submitFormMultipartRoute(panelId: PanelId): Route =
    entity(as[Multipart.FormData]) { formData =>
      val collectedF =
        formData.parts
          .mapAsync(1)(p => p.toStrict(60.seconds).map(s => (p.name, s.entity.data, p.filename)))
          .runWith(Sink.seq)
      onSuccess(collectedF) { parts =>
        // HEL-2221: part names are caller-chosen; refuse same-hash ones before `.toMap` builds a hashed map of them.
        if (RequestNameLimits.problem(parts.map(_._1)).isDefined) complete(StatusCodes.BadRequest, ErrorResponse(RequestNameLimits.Message)) else {
        // HEL-2270: parsed as the JSON branch parses its body; a part that is not a JSON object is refused the same way, and
        // nothing of it is logged (a parser's message quotes its input). An absent part is no values.
        val values: Option[Map[String, JsValue]] = parts.collectFirst { case ("values", data, _) => data } match {
          case None       => Some(Map.empty)
          case Some(data) => Try(DatasetBody.parse(data)).toOption.collect { case o: JsObject => o.fields }
        }
        val files: Map[String, (String, Array[Byte])] = parts.collect {
          case (name, data, Some(filename)) if name != "values" => name -> (filename, data.toArray)
        }.toMap
        values.fold[Route](reject(DatasetBody.notJson))(found => completeSubmit(panelService.submitForm(panelId, found, user, files)))
        }
      }
    }
}
