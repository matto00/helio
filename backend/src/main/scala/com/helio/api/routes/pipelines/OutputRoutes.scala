package com.helio.api.routes.pipelines

import com.helio.api.routes.ServiceResponse
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.api.protocols.IdParsing.{OutputIdSegment, PipelineIdSegment}
import com.helio.api.protocols.pipelines.{CreateOutputRequest, HistoryPayloadLimitsResponse, OutputResponse, OutputsResponse, UpdateOutputRequest}
import com.helio.domain.history.PayloadHistoryConfig
import com.helio.infrastructure.persistence.pipelines.{NodePayloadHistoryRepository, PipelineScheduleRepository}
import com.helio.domain.model.{AuthenticatedUser, Page, PagedResult, ScheduleKind}
import com.helio.domain.util.ScheduleCadence
import com.helio.services.pipelines.{OutputHistoryService, OutputService}
import com.helio.api.http.RateLimitDirective
import com.helio.api.protocols.pipelines.{OutputHistoryResponses, OutputInsightHistoryResponse, OutputInsightRefreshResponse, OutputInsightResponse}
import com.helio.services.insights.{InsightRenderService, OutputInsightReadService}
import com.helio.domain.insights.InsightTrigger
import spray.json.{JsObject, JsString, JsonParser}
import scala.util.Try

import scala.concurrent.{ExecutionContext, Future}

/** Thin HTTP shell for `/api/pipelines/:id/outputs` and `/api/outputs/:id`
 *  (HEL-906, P1.3 of the Pipelines & Outputs remodel). All logic in
 *  [[OutputService]]. Mounted ONCE in `ApiRoutes.scala`, as
 *  `concat(nestedRoutes, topLevelRoutes)` (see `routes` below) — the two
 *  path families (`pipelines/:id/outputs` vs. the top-level `outputs`
 *  prefix) don't nest cleanly under one `pathPrefix`, so they're built as
 *  two internal `Route` vals and concatenated once at the single mount
 *  site, not mounted twice. */
class OutputRoutes(
    outputService: OutputService,
    user:          AuthenticatedUser,
    // HEL-1273: optional so fixtures without a DbContext (no history repository) simply don't
    // serve `GET /api/outputs/:id/history`.
    historyService: Option[OutputHistoryService] = None,
    // HEL-1331: when present, every REST Output response carries `historyPayloadsAvailable`
    // (pipeline owner's tier). Absent in bare fixtures, which then omit the field.
    payloadAvailability: Option[(NodePayloadHistoryRepository, PayloadHistoryConfig)] = None,
    // HEL-1742: absent in fixtures that build no insight repository; then the insight routes are not served.
    insightReadService: Option[OutputInsightReadService] = None,
    // HEL-1743 D9: the manual refresh route, its OWN rate limiter and per-window budget. Absent in fixtures with no render service.
    insightRefresh: Option[InsightRefreshWiring] = None,
    // HEL-2258 D12: absent in fixtures with no schedule repository, which then omit `live`.
    liveSchedules: Option[PipelineScheduleRepository] = None
)(implicit ec: ExecutionContext)
    extends JsonProtocols {

  /** Stamps `live` on an already-authorized response: its pipeline has an enabled schedule of a minute or faster. */
  private def withLive(response: OutputResponse): Future[OutputResponse] =
    liveSchedules.fold(Future.successful(response)) { repo =>
      repo.listEnabledForPipelinesInternal(Set(response.pipelineId)).map { schedules =>
        response.copy(live = Some(schedules.exists(s => ScheduleKind.fromString(s.kind).exists(ScheduleCadence.isFrequent(_, s.expression)))))
      }
    }

  /** Stamps `historyPayloadsAvailable` on already-authorized responses with one batched lookup
   *  (never the requesting user's tier). */
  private def withAvailability(responses: Vector[OutputResponse]): Future[Vector[OutputResponse]] =
    payloadAvailability match {
      case None => Future.successful(responses)
      case Some((repo, config)) =>
        val limits = HistoryPayloadLimitsResponse.from(config)
        repo.payloadsAvailableFor(responses.map(_.pipelineId).toSet, config).map { available =>
          responses.map(r =>
            r.copy(
              historyPayloadsAvailable = Some(available.getOrElse(r.pipelineId, false)),
              historyPayloadLimits = Some(limits)
            )
          )
        }
    }

  /** `GET/POST /api/pipelines/:id/outputs` */
  val nestedRoutes: Route =
    pathPrefix("pipelines" / PipelineIdSegment / "outputs") { pipelineId =>
      pathEndOrSingleSlash {
        concat(
          get {
            parameter("nodeStepId".optional) { nodeStepId =>
              ServiceResponse.runWith(outputService.listByPipeline(pipelineId, nodeStepId, user)) { outputs =>
                // HEL-1579 (design.md D13): `panelCount` per item from the same batched lookup `GET /api/outputs` uses,
                // so the spine's OUTPUTS section needs no per-Output `GET /api/outputs/:id/panels`. Same ACL as
                // `listPanels`: `listByPipeline` already required any level of access on this pipeline, and
                // `listPanels` is readable by exactly those callers (the `outputs_select` policy is the same predicate).
                onSuccess(outputService.configsFor(outputs)) { configs =>
                  onSuccess(outputService.panelCountsFor(outputs)) { counts =>
                    onSuccess(withAvailability(outputs.map(o =>
                      outputResponseFrom(o, configs.getOrElse(o.id.value, JsObject.empty), Some(counts.getOrElse(o.id.value, 0)))
                    ))) { items =>
                      complete(OutputsResponse(items))
                    }
                  }
                }
              }
            }
          },
          post {
            entity(as[CreateOutputRequest]) { req =>
              ServiceResponse.runWith(outputService.create(pipelineId, req, user)) { case (output, config) =>
                onSuccess(withAvailability(Vector(outputResponseFrom(output, config)))) { items =>
                  complete(StatusCodes.Created -> items.head)
                }
              }
            }
          }
        )
      }
    }

  /** `GET/PATCH/DELETE /api/outputs/:id` plus `GET /api/outputs/:id/panels` */
  val topLevelRoutes: Route =
    pathPrefix("outputs" / OutputIdSegment) { outputId =>
      concat(
        pathEndOrSingleSlash {
          concat(
            get {
              ServiceResponse.runWith(outputService.findById(outputId, user)) { case (output, config) =>
                onSuccess(withAvailability(Vector(outputResponseFrom(output, config))).flatMap(items => withLive(items.head))) { item => complete(item) }
              }
            },
            patch {
              entity(as[UpdateOutputRequest]) { req =>
                ServiceResponse.runWith(outputService.update(outputId, req, user)) { case (output, config) =>
                  onSuccess(withAvailability(Vector(outputResponseFrom(output, config)))) { items => complete(items.head) }
                }
              }
            },
            delete {
              ServiceResponse.run(outputService.delete(outputId, user))(identity)
            }
          )
        },
        path("panels") {
          get {
            ServiceResponse.run(outputService.listPanels(outputId, user))(identity)
          }
        },
        // HEL-1273: history + resolved `config.compare` comparison. `read` authorizes through the
        // sharing-aware `findById`, so a non-grantee and an unknown id both get the same 404.
        path("history") {
          get {
            parameters("limit".optional, "since".optional) { (limitRaw, sinceRaw) =>
              OutputHistoryQueryParsing.parse(limitRaw, sinceRaw) match {
                case Left(err) => complete(StatusCodes.BadRequest, ErrorResponse(err))
                case Right(q) =>
                  historyService.fold(reject: Route) { svc =>
                    ServiceResponse.run(svc.read(outputId, user, q.limit, q.since))(r => OutputHistoryResponses.authenticated(outputId.value, r))
                  }
              }
            }
          }
        },
        // HEL-1276: a stored row payload for one history point. Authenticated only (never mounted on
        // the public routes); the same `findById` ACL as `history`, so a stranger gets the same 404.
        path("history" / JavaUUID / "rows") { pointId =>
          get {
            historyService.fold(reject: Route) { svc =>
              ServiceResponse.run(svc.payloadRows(outputId, pointId, user))(r => OutputHistoryResponses.payload(outputId.value, r))
            }
          }
        },
        // HEL-1742: latest good render + last attempt status. Read-only; a stranger, an unknown id and a
        // non-insight Output all get the same 404 (`findById` ACL + kind check inside the service).
        path("insight") {
          get {
            insightReadService.fold(reject: Route) { svc =>
              ServiceResponse.run(svc.read(outputId, user))(r => OutputInsightResponse(outputId.value, r.render, r.lastAttempt, r.privileged))
            }
          }
        },
        path("insight" / "history") {
          get {
            parameters("limit".optional, "since".optional) { (limitRaw, sinceRaw) =>
              OutputHistoryQueryParsing.parse(limitRaw, sinceRaw) match {
                case Left(err) => complete(StatusCodes.BadRequest, ErrorResponse(err))
                case Right(q) =>
                  insightReadService.fold(reject: Route) { svc =>
                    ServiceResponse.run(svc.history(outputId, user, q.limit, q.since))(h => OutputInsightHistoryResponse(outputId.value, h.items))
                  }
              }
            }
          }
        },
        // HEL-1743 D9/D13: starts a render and answers 202 without waiting on the model; the result is `lastAttempt` on
        // `GET /insight`. Owner and editors only (a viewer is 403; a stranger, an unknown id and a non-insight Output are the
        // same 404, decided inside the service). The optional body `{"trigger":"pin"}` records the attempt as `pin`.
        path("insight" / "refresh") {
          post {
            insightRefresh.fold(reject: Route) { wiring =>
              wiring.limiter.rateLimit(wiring.requestsPerWindow) {
                entity(as[String]) { body =>
                  InsightRefreshBody.trigger(body) match {
                    case Left(msg) => complete(StatusCodes.BadRequest, ErrorResponse(msg))
                    case Right(trigger) =>
                      ServiceResponse.run(wiring.service.refresh(outputId, user, trigger))(a =>
                        StatusCodes.Accepted -> OutputInsightRefreshResponse(a.outputId, a.started)
                      )
                  }
                }
              }
            }
          }
        },
        path("assertion-status") {
          get {
            ServiceResponse.run(outputService.assertionStatus(outputId, user))(identity)
          }
        },
        // HEL-1188 design.md D1: same ACL block as `rows`/`panels`/`assertion-status` above
        // (`outputRepo.findById`'s sharing-aware select, via `OutputService.filterCapabilities`).
        path("filter-capabilities") {
          get {
            ServiceResponse.run(outputService.filterCapabilities(outputId, user))(outputFilterCapabilitiesResponseFrom)
          }
        },
        // HEL-1188 design.md D4: `column` is REQUIRED -- there is no "list every column's
        // distinct values" mode, unlike `filter-capabilities`' full-schema sweep. A missing
        // `column` falls through to Pekko's default `MissingQueryParamRejection` handling
        // (`TopLevelErrorHandlers.topLevelRejectionHandler` maps it to this app's `ErrorResponse`
        // JSON envelope at 400, same as every other required-parameter rejection in this app).
        path("distinct-values") {
          get {
            parameter("column") { column =>
              ServiceResponse.run(outputService.distinctValues(outputId, user, column))(values =>
                outputDistinctValuesResponseFrom(column, values)
              )
            }
          }
        },
        // HEL-906 cycle 7: `GET /api/outputs/:id/rows` (P1.4's `get_output_rows` dependency),
        // offset/limit paginated -- mirrors `PublicDashboardRoutes`' own offset/limit param
        // parsing convention (negative offset -> 400 before reaching the service).
        // HEL-1027 design.md D1/D3/task 3.2: `sort`/`filter` SHAPE validation (direction against
        // a closed 2-value set; `filter`'s JSON well-formedness) happens HERE, in Scala, before
        // either reaches `OutputService.rows` -- that service layer separately validates the
        // named COLUMN(s) against the Output's own schema (D2/D3), a check this route cannot make
        // without the Output already in hand.
        path("rows") {
          get {
            parameters(
              "offset".as[Int].withDefault(Page.Default.offset),
              "limit".as[Int].withDefault(Page.Default.limit),
              "sort".optional,
              "filter".optional
            ) { (offsetRaw, limitRaw, sortRaw, filterRaw) =>
              if (offsetRaw < 0)
                complete(StatusCodes.BadRequest, ErrorResponse("offset must not be negative"))
              else
                (OutputRowsQueryParsing.parseSortParam(sortRaw), OutputRowsQueryParsing.parseFilterParam(filterRaw)) match {
                  case (Left(err), _) => complete(StatusCodes.BadRequest, ErrorResponse(err))
                  case (_, Left(err)) => complete(StatusCodes.BadRequest, ErrorResponse(err))
                  case (Right(sortParam), Right(filterParam)) =>
                    val page = Page(offset = offsetRaw, limit = math.min(limitRaw, Page.MaxLimit))
                    ServiceResponse.run(outputService.rows(outputId, page, user, sortParam, filterParam))(identity)
                }
            }
          }
        }
      )
    }

  /** `GET /api/outputs` (HEL-906 cycle 7, task 2.6, absorbs HEL-722) -- lean paginated list of
   *  every Output the caller OWNS. Mounted alongside `topLevelRoutes`' `outputs/:id` branch --
   *  matched FIRST (`pathEndOrSingleSlash` on the bare `outputs` prefix, before
   *  `OutputIdSegment` gets a chance to swallow it), same ordering discipline `PipelineRoutes`
   *  uses for its own `analyze-proposal` vs. `PipelineIdSegment` literal-segment conflict. */
  val listRoutes: Route =
    path("outputs") {
      pathEndOrSingleSlash {
        get {
          parameters("offset".as[Int].withDefault(Page.Default.offset), "limit".as[Int].withDefault(Page.Default.limit)) { (offsetRaw, limitRaw) =>
            if (offsetRaw < 0)
              complete(StatusCodes.BadRequest, ErrorResponse("offset must not be negative"))
            else {
              val page = Page(offset = offsetRaw, limit = math.min(limitRaw, Page.MaxLimit))
              onSuccess(outputService.listAll(user, page)) { result =>
                onSuccess(outputService.panelCountsFor(result.items)) { counts =>
                  onSuccess(outputService.configsFor(result.items)) { configs =>
                    val built = result.items.map(o =>
                      outputResponseFrom(o, configs.getOrElse(o.id.value, JsObject.empty), Some(counts.getOrElse(o.id.value, 0)))
                    )
                    onSuccess(withAvailability(built)) { items =>
                      complete(PagedResult(items, result.total, result.offset, result.limit))
                    }
                  }
                }
              }
            }
          }
        }
      }
    }

  val routes: Route = concat(nestedRoutes, listRoutes, topLevelRoutes)
}

/** The refresh route's collaborators: the service, the limiter that is its own (never the general `/api` one) and its budget. */
final case class InsightRefreshWiring(service: InsightRenderService, limiter: RateLimitDirective, requestsPerWindow: Int)

/** HEL-1743 D13: `{"trigger":"pin"}` is the only accepted body value; no body (or an empty object) means `manual`. */
object InsightRefreshBody {
  def trigger(raw: String): Either[String, InsightTrigger] =
    if (raw.trim.isEmpty) Right(InsightTrigger.Manual)
    else
      Try(JsonParser(raw)).toEither.left.map(_ => "Body must be JSON").flatMap {
        case o: JsObject if o.fields.isEmpty                                                  => Right(InsightTrigger.Manual)
        case o: JsObject if o.fields.keySet == Set("trigger") && o.fields("trigger") == JsString("pin") => Right(InsightTrigger.Pin)
        case _ => Left("Body may only be {\"trigger\":\"pin\"}")
      }
}
