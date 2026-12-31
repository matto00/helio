package com.helio.services

import com.helio.domain.model.Dashboard
import com.helio.services.auth.AuthRefusal

/** Domain failure model returned by services on the `Left` channel of
 *  `Future[Either[ServiceError, A]]`.
 *
 *  Services are HTTP-agnostic — they return `ServiceError` values, and the
 *  HTTP layer (`ServiceResponse.complete`) maps each variant to the appropriate
 *  status code + `ErrorResponse(message)` body.
 *
 *  This is intentionally a small, closed set. Anything that can't be cleanly
 *  expressed as one of these belongs in the `Future`'s failure channel
 *  (i.e., a thrown exception), which the route adapter surfaces as 500.
 */
sealed trait ServiceError {
  def message: String
}

object ServiceError {
  final case class BadRequest(message: String) extends ServiceError
  final case class Unauthorized(message: String = "Invalid email or password") extends ServiceError
  final case class NotFound(message: String = "Not found") extends ServiceError
  final case class Forbidden(message: String = "Forbidden") extends ServiceError
  final case class Conflict(message: String) extends ServiceError
  /** 409 for a dashboard layout write whose layout version moved since the writer read it (HEL-1457): the write
   *  was refused and nothing was stored. Carries the dashboard as it is now so a client can rebase without a list
   *  refetch. Same status as [[Conflict]]; `ServiceResponse.completeError` emits the richer body. */
  final case class LayoutConflict(current: Dashboard) extends ServiceError {
    override def message: String = LayoutConflict.Message
  }
  object LayoutConflict {
    val Message: String = "This dashboard's layout was changed elsewhere; the layout was not saved."
  }
  /** 422 Unprocessable Entity — the request was well-formed but couldn't be
   *  processed due to semantic issues (e.g. pipeline source type unsupported,
   *  execution failed for a request-supplied input). */
  final case class UnprocessableEntity(message: String) extends ServiceError
  /** 422 for a pipeline execution refused because a step's own configuration is missing or
   *  invalid (HEL-1147). A sibling of [[UnprocessableEntity]] (same status, `message` unchanged)
   *  that additionally names the failing step so the client can render the clean `reason`.
   *  `ServiceResponse.completeError` emits it as `StepConfigErrorResponse`. */
  final case class StepConfigInvalid(stepId: String, stepKind: String, reason: String, message: String) extends ServiceError
  /** 409 for a preview or sample of a source that is billed per read (HEL-2288): nothing was read. There is no "read anyway" for a
   *  preview; a run is the request. `ServiceResponse.completeError` emits it with code `SOURCE_READ_BILLED`. */
  final case class SourceReadBilled(message: String) extends ServiceError
  /** 409 for a schedule write that would make a live schedule the pipeline or account may not have (HEL-2258), code
   *  `LIVE_SCHEDULE_NOT_ALLOWED`. */
  final case class LiveScheduleNotAllowed(message: String) extends ServiceError
  /** 409 for a definition change a live pipeline may not take (HEL-2258), code `LIVE_SCHEDULE_REFUSED`. */
  final case class LiveScheduleRefused(message: String) extends ServiceError
  /** One patch-set edit whose target changed since the preview its fingerprint came from. */
  final case class StaleTarget(index: Int, kind: String, id: String)
  /** 409 for a patch-set apply refused because a target changed since it was previewed (HEL-1458).
   *  `ServiceResponse.completeError` emits it as `PatchSetStaleResponse`; `message` itself names every
   *  stale target because MCP clients forward only `message`. */
  final case class PatchSetStale(staleTargets: Vector[StaleTarget], message: String, currentFingerprint: Option[String] = None) extends ServiceError
  /** 409 for a patch-set apply refused because the same caller already applied this `proposalId` (HEL-1522).
   *  `ServiceResponse.completeError` emits it as `PatchSetAlreadyAppliedResponse` (a plain `Conflict` renders without
   *  a `code`, and clients distinguish 409s only by `code`). */
  final case class PatchSetAlreadyApplied(message: String) extends ServiceError
  /** What a draft save removes beyond what the client confirmed (HEL-1629): the steps, Outputs, bound panels and targeting
   *  alert rules, computed under the save's locks. */
  final case class CascadeImpact(stepIds: Vector[String], outputIds: Vector[String], panelIds: Vector[String], alertRuleIds: Vector[String], hints: Vector[String], rootIds: Vector[String] = Vector.empty)
  /** 422 for a draft save whose removals are not all covered by `confirmCascade` (HEL-1629); nothing was written.
   *  `ServiceResponse.completeError` emits it as `DraftCascadeRequiredResponse`. */
  final case class CascadeConfirmationRequired(impact: CascadeImpact, message: String) extends ServiceError
  /** 403/409 for an auth attempt refused with a stable `code` (HEL-1856: a password sign-up on a Google account's email).
   *  `ServiceResponse.completeError` emits it as `AuthErrorResponse`; the status comes from the refusal's kind. */
  final case class AuthRefused(refusal: AuthRefusal) extends ServiceError {
    override def message: String = refusal.message
  }
  /** Upstream / external service failure — used by connector preview / refresh
   *  paths that propagate REST or SQL fetch errors back as 502. */
  final case class BadGateway(message: String) extends ServiceError
  final case class InternalError(message: String) extends ServiceError
  /** 413 Request Entity Too Large — used by content-connector ingestion paths
   *  (HEL-215) whose size check necessarily lives at the service layer (the
   *  route never sees the fetched bytes for URL-based ingestion, only the
   *  URL). CSV's existing oversized-upload check lives entirely at the route
   *  layer and doesn't need this variant. */
  final case class PayloadTooLarge(message: String) extends ServiceError
  /** 429 Too Many Requests — the pipeline-run guard's rejection (HEL-505 design.md Decision 1):
   *  either the per-user rate limit or the per-user concurrency cap was exceeded.
   *  `retryAfterSeconds` becomes the response's `Retry-After` header (`ServiceResponse
   *  .completeError`), mirroring `RateLimitDirective`'s existing 429 shape so the wire contract is
   *  consistent between the general per-request limiter and this service-layer guard. */
  final case class TooManyRequests(retryAfterSeconds: Long, reason: String) extends ServiceError {
    override def message: String = reason
  }
  /** 503 Service Unavailable with `Retry-After` (HEL-1964): a source read refused because this instance's read pool or the connector
   *  owner's slots are full. Transient and not the caller's configuration, so unlike a 422 limit refusal a later retry can succeed;
   *  `ServiceResponse.completeError` sends `retryAfterSeconds` as the `Retry-After` header, like [[TooManyRequests]]. */
  final case class ServiceUnavailable(message: String, retryAfterSeconds: Long) extends ServiceError
}
