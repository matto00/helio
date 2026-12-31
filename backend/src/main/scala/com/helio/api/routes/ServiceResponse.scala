package com.helio.api.routes

import org.apache.pekko.http.scaladsl.marshalling.ToResponseMarshallable
import org.apache.pekko.http.scaladsl.model.{HttpHeader, StatusCode, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.`Retry-After`
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.protocols.auth.AuthErrorResponse
import com.helio.services.auth.{AuthRefusal, AuthRefusalKind}
import com.helio.api.{DraftCascadeImpactResponse, DraftCascadeRequiredResponse, ErrorResponse, JsonProtocols, LiveScheduleRefusalResponse, PatchSetAlreadyAppliedResponse, PatchSetStaleResponse, SourceReadBilledResponse, StaleTargetResponse, StepConfigErrorResponse}
import com.helio.api.protocols.dashboards.{DashboardResponse, LayoutConflictResponse}
import com.helio.services.ServiceError

import scala.concurrent.Future

/** Bridge between services (`Future[Either[ServiceError, A]]`) and Pekko HTTP.
 *
 *  A single call site keeps route files free of the boilerplate that would
 *  otherwise be duplicated for every endpoint:
 *
 *  {{{
 *  ServiceResponse.run(panelService.update(id, req, user))(panel =>
 *    PanelResponse.fromDomain(panel)
 *  )
 *  }}}
 *
 *  Wire shape is preserved byte-for-byte: each `ServiceError` variant maps to
 *  the same status code + `ErrorResponse(message)` body that the pre-CS2b
 *  routes emitted inline. */
object ServiceResponse extends JsonProtocols {

  /** Complete the route from a service result. `success` builds the marshalled
   *  response body from the `Right` value; the response status is taken from
   *  the marshallable itself (e.g. wrap in `StatusCodes.Created -> body` to
   *  override the default `200 OK`). */
  def run[A](result: Future[Either[ServiceError, A]])(
      success: A => ToResponseMarshallable
  ): Route =
    onSuccess(result) {
      case Right(a) => complete(success(a))
      case Left(e)  => completeError(e)
    }

  /** Variant for endpoints whose success path returns `204 NoContent` (e.g. DELETE). */
  def runNoContent(result: Future[Either[ServiceError, Unit]]): Route =
    onSuccess(result) {
      case Right(_) => complete(StatusCodes.NoContent)
      case Left(e)  => completeError(e)
    }

  /** Variant of `runNoContent` for endpoints whose success path needs to
   *  attach a header computed from the service result before completing
   *  `204` (HEL-560: `DELETE /api/metrics/:id` returns the unbound panel
   *  count via `X-Unbound-Panel-Count` rather than a response body, keeping
   *  the existing body-less contract additive/non-breaking). */
  def runNoContentWithHeader[A](result: Future[Either[ServiceError, A]])(header: A => HttpHeader): Route =
    onSuccess(result) {
      case Right(a) => respondWithHeader(header(a)) { complete(StatusCodes.NoContent) }
      case Left(e)  => completeError(e)
    }

  /** Variant of `run` for endpoints whose success path needs to attach its
   *  own directives around the completed response (e.g. `setCookie` — HEL-287
   *  login/register/OAuth-callback, which set the session cookie from a
   *  value only known once the service `Future` completes, so it can't be
   *  wrapped as a static outer directive the way `setCookie` normally is). */
  def runWith[A](result: Future[Either[ServiceError, A]])(success: A => Route): Route =
    onSuccess(result) {
      case Right(a) => success(a)
      case Left(e)  => completeError(e)
    }

  /** HEL-505 (design.md Decision 1): `TooManyRequests` carries a `Retry-After` header, unlike
   *  every other variant — mirrors `RateLimitDirective.rateLimit`'s existing
   *  `respondWithHeader(`Retry-After`(...)) & complete(...)` shape so a caller sees the identical
   *  wire contract whether the 429 came from the general per-request limiter or this service-layer
   *  guard. */
  private def completeError(e: ServiceError): Route = e match {
    case ServiceError.TooManyRequests(retryAfterSeconds, _) =>
      respondWithHeader(`Retry-After`(retryAfterSeconds)) {
        complete(statusCodeFor(e), ErrorResponse(e.message))
      }
    case ServiceError.ServiceUnavailable(_, retryAfterSeconds) =>
      respondWithHeader(`Retry-After`(retryAfterSeconds)) {
        complete(statusCodeFor(e), ErrorResponse(e.message))
      }
    case ServiceError.StepConfigInvalid(stepId, stepKind, reason, message) =>
      complete(
        statusCodeFor(e),
        StepConfigErrorResponse(message, StepConfigInvalidCode, stepId, stepKind, reason)
      )
    case ServiceError.LayoutConflict(current) =>
      complete(statusCodeFor(e), LayoutConflictResponse(e.message, DashboardResponse.fromDomain(current)))
    case ServiceError.PatchSetStale(staleTargets, message, currentFingerprint) =>
      complete(
        statusCodeFor(e),
        PatchSetStaleResponse(message, PatchSetStaleCode, staleTargets.map(t => StaleTargetResponse(t.index, t.kind, t.id)), currentFingerprint)
      )
    case ServiceError.CascadeConfirmationRequired(impact, message) =>
      complete(
        statusCodeFor(e),
        DraftCascadeRequiredResponse(
          message, CascadeConfirmationRequiredCode,
          DraftCascadeImpactResponse(impact.stepIds, impact.outputIds, impact.panelIds, impact.alertRuleIds, impact.hints, impact.rootIds)
        )
      )
    case ServiceError.PatchSetAlreadyApplied(message) =>
      complete(statusCodeFor(e), PatchSetAlreadyAppliedResponse(message, PatchSetAlreadyAppliedCode))
    case ServiceError.AuthRefused(refusal) =>
      complete(statusCodeFor(e), AuthErrorResponse(refusal.message, refusal.code))
    case ServiceError.SourceReadBilled(message) =>
      complete(statusCodeFor(e), SourceReadBilledResponse(message, SourceReadBilledCode))
    case ServiceError.LiveScheduleNotAllowed(message) =>
      complete(statusCodeFor(e), LiveScheduleRefusalResponse(message, LiveScheduleNotAllowedCode))
    case ServiceError.LiveScheduleRefused(message) =>
      complete(statusCodeFor(e), LiveScheduleRefusalResponse(message, LiveScheduleRefusedCode))
    case _ => complete(statusCodeFor(e), ErrorResponse(e.message))
  }

  /** HEL-1856: the single place an [[AuthRefusal]]'s kind becomes an HTTP status (`OAuthRoutes` uses it too). */
  private[routes] def authRefusalStatus(refusal: AuthRefusal): StatusCode = refusal.kind match {
    case AuthRefusalKind.Unverified => StatusCodes.Forbidden
    case AuthRefusalKind.Conflict   => StatusCodes.Conflict
    case AuthRefusalKind.FeatureOff => StatusCodes.Forbidden
    case AuthRefusalKind.NotSetUp   => StatusCodes.ServiceUnavailable
  }

  /** Wire `code` of a [[ServiceError.PatchSetAlreadyApplied]] body (HEL-1522). */
  val PatchSetAlreadyAppliedCode: String = "PATCH_SET_ALREADY_APPLIED"

  /** Wire `code` of a [[ServiceError.CascadeConfirmationRequired]] body (HEL-1629). */
  val CascadeConfirmationRequiredCode: String = "CASCADE_CONFIRMATION_REQUIRED"

  /** Wire `code` of a [[ServiceError.PatchSetStale]] body (HEL-1458). */
  val PatchSetStaleCode: String = "PATCH_SET_STALE"

  /** Wire `code` of a [[ServiceError.SourceReadBilled]] body (HEL-2288). */
  val SourceReadBilledCode: String = "SOURCE_READ_BILLED"

  /** Wire `code`s of a [[ServiceError.LiveScheduleNotAllowed]] and [[ServiceError.LiveScheduleRefused]] body (HEL-2258). */
  val LiveScheduleNotAllowedCode: String = "LIVE_SCHEDULE_NOT_ALLOWED"
  val LiveScheduleRefusedCode: String    = "LIVE_SCHEDULE_REFUSED"

  /** Wire `code` of a [[ServiceError.StepConfigInvalid]] body (HEL-1147). */
  val StepConfigInvalidCode: String = "STEP_CONFIG_INVALID"

  /** Status-code mapping for each `ServiceError` variant — `private[routes]` (not `private`) so
   *  `DashboardAuthoringRoutes`'s bespoke completion helper (HEL-401 design.md D1: `completeError`
   *  above hardcodes the generic `ErrorResponse` and can't thread an extra `kind` field) can reuse
   *  the SAME mapping rather than duplicating this switch — the only thing that route bypasses is
   *  the response BODY shape, never the status-code contract every route already relies on. */
  private[routes] def statusCodeFor(e: ServiceError): StatusCode = e match {
    case ServiceError.BadRequest(_)          => StatusCodes.BadRequest
    case ServiceError.Unauthorized(_)        => StatusCodes.Unauthorized
    case ServiceError.NotFound(_)            => StatusCodes.NotFound
    case ServiceError.Forbidden(_)           => StatusCodes.Forbidden
    case ServiceError.Conflict(_)            => StatusCodes.Conflict
    case ServiceError.LayoutConflict(_)      => StatusCodes.Conflict
    case ServiceError.UnprocessableEntity(_) => StatusCodes.UnprocessableEntity
    case ServiceError.StepConfigInvalid(_, _, _, _) => StatusCodes.UnprocessableEntity
    case ServiceError.PatchSetStale(_, _, _) => StatusCodes.Conflict
    case ServiceError.CascadeConfirmationRequired(_, _) => StatusCodes.UnprocessableEntity
    case ServiceError.PatchSetAlreadyApplied(_) => StatusCodes.Conflict
    case ServiceError.SourceReadBilled(_)    => StatusCodes.Conflict
    case ServiceError.LiveScheduleNotAllowed(_) => StatusCodes.Conflict
    case ServiceError.LiveScheduleRefused(_) => StatusCodes.Conflict
    case ServiceError.AuthRefused(refusal)   => authRefusalStatus(refusal)
    case ServiceError.BadGateway(_)          => StatusCodes.BadGateway
    case ServiceError.InternalError(_)       => StatusCodes.InternalServerError
    case ServiceError.PayloadTooLarge(_)     => StatusCodes.RequestEntityTooLarge
    case ServiceError.TooManyRequests(_, _)  => StatusCodes.TooManyRequests
    case ServiceError.ServiceUnavailable(_, _) => StatusCodes.ServiceUnavailable
  }
}
