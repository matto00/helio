package com.helio.api.protocols.assistant

import com.helio.domain.json.CuratedDecode.{curatedDecodeError}
import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import spray.json._

//
// `AssistantConversationRoutes`'s HTTP surface (design.md D5). `firstMessage`/`turns`/`transcript`
// carry the caller-facing Claude tool-message shape as raw `JsValue`, deliberately -- `ClaudeContentBlock`/
// `ClaudeToolMessage` (`com.helio.infrastructure.ai`) get their OWN spray-json formatter, but it's declared
// repository-internal (`AssistantConversationRepository`'s companion object, design.md D3), never
// under `com.helio.api.protocols` (this package would have to depend on `com.helio.infrastructure` to
// reach it, backwards from this codebase's layering). `AssistantConversationRoutes` converts
// `JsValue <-> ClaudeToolMessage` at the route boundary, importing that repository-internal format
// explicitly -- this file only ever sees opaque JSON for those fields.

/** `POST /api/assistant-conversations` request. `firstMessage`, when supplied, seeds the
 *  conversation's initial transcript and (absent an explicit `title`) drives title derivation
 *  (design.md D6). Both are optional -- a call supplying neither still succeeds, with `title`
 *  defaulting to `"New conversation"` (`AssistantConversationService.resolveTitle`). */
final case class CreateAssistantConversationRequest(title: Option[String], firstMessage: Option[JsValue])

/** `POST /api/assistant-conversations/:id/messages` request — appends one or more turns
 *  (design.md D2: the WHOLE blob is re-written, never appended-in-place). */
final case class AppendAssistantConversationTurnRequest(turns: Vector[JsValue])

/** `PATCH /api/assistant-conversations/:id` request — pin/unpin and/or rename (design.md D5/D6).
 *  Both fields are plain `Option` (absent = unchanged); a rename is permanent, never re-derived. HEL-1755 `model`:
 *  absent = unchanged, `null` = clear (back to the effective default), a string = set (400 unless selectable). */
final case class UpdateAssistantConversationRequest(
    pinned: Option[Boolean],
    title: Option[String],
    model: Option[Option[String]] = None
)

/** `POST /api/assistant-conversations/:id/converse` request (HEL-665 reopened composer ticket,
 *  design.md D7) — the one new user-typed message to send. Reuses the existing
 *  [[AssistantConversationResponse]] shape for the return value; no new response type needed, since
 *  the endpoint returns exactly what `GET /:id` already returns.
 *
 *  `idempotencyKey` (HEL-698 design.md D5) — an optional client-generated retry key. Normalized at
 *  the route boundary (trim, blank → absent, longer than 128 chars → `400`), never here — this
 *  case class carries whatever the client sent, unnormalized. spray-json omits `None` on the wire,
 *  so a keyless request is byte-identical to before this change. */
final case class ConverseRequest(message: String, idempotencyKey: Option[String] = None, model: Option[String] = None)

/** List-item shape (`GET /api/assistant-conversations`) — deliberately compact, no transcript
 *  (design.md D5). */
final case class AssistantConversationSummaryResponse(
    id: String,
    title: String,
    pinned: Boolean,
    updatedAt: String,
    model: Option[String] = None,
    effectiveModel: String = ""
)

/** Get-one shape (`GET /api/assistant-conversations/:id`) — summary fields plus the transcript,
 *  itself opaque JSON (see this file's header comment). `hopBudgetExhausted`/`searchedWithNoResults`
 *  (HEL-667 design.md D1) are ephemeral, converse-response-only signals describing the turn that
 *  JUST completed: populated (`Some(...)`, whatever the boolean value) only by `POST /:id/converse`,
 *  always `None` on `GET /:id` — never persisted facts about the conversation as a whole, and never
 *  retrofitted onto a historical turn.
 *
 *  `lastIdempotencyKey` (HEL-698 design.md D5) — UNLIKE the two ephemeral signals above, this IS a
 *  persisted fact about the conversation (the key of the most recent keyed append), so it's populated
 *  on BOTH `GET /:id` and converse responses — exactly what client-side reconciliation needs. `None`
 *  until the first keyed append ever occurs. HEL-1755: `model` is the stored selection (null = none) and
 *  `effectiveModel` the server-resolved model the next turn will use. HEL-1637: `stopReason`/`stopMessage` are converse-only
 *  like `hopBudgetExhausted` (absent on GET): what ended the turn and, for a stop, the plain-language message shown. */
final case class AssistantConversationResponse(
    id: String,
    title: String,
    pinned: Boolean,
    updatedAt: String,
    transcript: JsValue,
    hopBudgetExhausted: Option[Boolean] = None,
    searchedWithNoResults: Option[Boolean] = None,
    lastIdempotencyKey: Option[String] = None,
    model: Option[String] = None,
    effectiveModel: String = "",
    stopReason: Option[String] = None,
    stopMessage: Option[String] = None,
    proposalOutcomes: Vector[ProposalOutcomeResponse] = Vector.empty
)

/** One selectable model in [[AssistantModelsResponse]] (HEL-1755 D8). */
final case class AssistantModelOption(id: String, label: String, betaWeight: Int)

/** An id with its label when the catalog defines one (a non-catalog server default has none). */
final case class AssistantModelRef(id: String, label: Option[String])

/** `GET /api/assistant-models` (HEL-1755 D8). `defaultModel` is the caller's resolved default for a NEW
 *  conversation (the user's default if still selectable, else the server default). */
final case class AssistantModelsResponse(models: Vector[AssistantModelOption], serverDefault: AssistantModelRef, defaultModel: AssistantModelRef)

/** Tier-gate failure body (HEL-703, design.md D7) -- rendered by `AssistantConversationRoutes`'s
 *  own bespoke completion helper for EVERY endpoint in this family, never `ServiceResponse.run`'s
 *  generic `ErrorResponse` (mirrors `AuthoringErrorResponse`'s reasoning exactly). `code` (not
 *  `kind`, deliberately -- this is a new cross-feature client contract, and `code` is the
 *  conventional axios-side name) is one of `TIER_FORBIDDEN` (403, `free`-tier, every endpoint) or
 *  `CHAT_LIMIT_REACHED` (429, `beta`-tier over the daily cap, converse only) -- `limit` is `Some`
 *  only for the latter. */
final case class TierErrorResponse(code: String, message: String, limit: Option[Int])

/** `503` body of `POST /:id/converse` when the turn outlasted the route's request timeout (HEL-2038, schema
 *  `converse-timeout-response.schema.json`, fixture `shared-test-fixtures/converse-timeout/response.json`). `code` is always
 *  `CONVERSE_TIMEOUT`. The turn is NOT cancelled: it keeps running and is saved under its idempotency key. */
final case class ConverseTimeoutResponse(code: String, message: String)

object ConverseTimeoutResponse {
  val Code = "CONVERSE_TIMEOUT"
  val Message = "The assistant is still working on this reply. It will appear here when it is ready."
  val body: ConverseTimeoutResponse = ConverseTimeoutResponse(Code, Message)
}

trait AssistantConversationProtocol extends SprayJsonSupport with DefaultJsonProtocol with AssistantProposalOutcomeProtocol {
  implicit val createAssistantConversationRequestFormat: RootJsonFormat[CreateAssistantConversationRequest] =
    jsonFormat2(CreateAssistantConversationRequest.apply)

  implicit val appendAssistantConversationTurnRequestFormat: RootJsonFormat[AppendAssistantConversationTurnRequest] =
    jsonFormat1(AppendAssistantConversationTurnRequest.apply)

  /** Hand-written so `model` can tell an absent key (unchanged) from `null` (clear) from a string (set). */
  implicit val updateAssistantConversationRequestFormat: RootJsonFormat[UpdateAssistantConversationRequest] =
    new RootJsonFormat[UpdateAssistantConversationRequest] {
      def write(r: UpdateAssistantConversationRequest): JsValue =
        JsObject(
          Map.empty[String, JsValue] ++
            r.pinned.map(p => "pinned" -> (JsBoolean(p): JsValue)) ++
            r.title.map(t => "title" -> (JsString(t): JsValue)) ++
            r.model.map(m => "model" -> m.map(v => JsString(v): JsValue).getOrElse(JsNull))
        )

      def read(json: JsValue): UpdateAssistantConversationRequest = {
        val fields = json.asJsObject.fields
        UpdateAssistantConversationRequest(
          pinned = fields.get("pinned").filter(_ != JsNull).map(_.convertTo[Boolean]),
          title  = fields.get("title").filter(_ != JsNull).map(_.convertTo[String]),
          model = fields.get("model").map {
            case JsNull      => None
            case JsString(m) => Some(m)
            case _           => curatedDecodeError("model must be a string or null")
          }
        )
      }
    }

  implicit val converseRequestFormat: RootJsonFormat[ConverseRequest] =
    jsonFormat3(ConverseRequest.apply)

  implicit val assistantConversationSummaryResponseFormat: RootJsonFormat[AssistantConversationSummaryResponse] =
    jsonFormat6(AssistantConversationSummaryResponse.apply)

  implicit val assistantConversationResponseFormat: RootJsonFormat[AssistantConversationResponse] =
    jsonFormat13(AssistantConversationResponse.apply)

  implicit val assistantModelOptionFormat: RootJsonFormat[AssistantModelOption] = jsonFormat3(AssistantModelOption.apply)
  implicit val assistantModelRefFormat: RootJsonFormat[AssistantModelRef]       = jsonFormat2(AssistantModelRef.apply)
  implicit val assistantModelsResponseFormat: RootJsonFormat[AssistantModelsResponse] =
    jsonFormat3(AssistantModelsResponse.apply)

  implicit val tierErrorResponseFormat: RootJsonFormat[TierErrorResponse] =
    jsonFormat3(TierErrorResponse.apply)

  implicit val converseTimeoutResponseFormat: RootJsonFormat[ConverseTimeoutResponse] =
    jsonFormat2(ConverseTimeoutResponse.apply)
}
