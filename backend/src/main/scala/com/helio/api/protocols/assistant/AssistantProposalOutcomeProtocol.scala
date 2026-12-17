package com.helio.api.protocols.assistant

import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import spray.json._

// HEL-2043: the wire shapes of an assistant proposal's recorded outcome (schemas/assistant/assistant-proposal-outcome.schema.json;
// fixtures shared-test-fixtures/assistant-proposal-outcomes/). `status` is one of applying | applied | rejected | failed |
// interrupted (the last is derived at read time, never stored). `kind` is dashboard | pipeline | combined | patch.

/** One thing an applied proposal changed that has a page: `kind` is `dashboard`, `pipeline` or `dataSource`. */
final case class ProposalOutcomeLink(kind: String, id: String, name: String)

final case class ProposalOutcomeResponse(
    toolUseId: String,
    kind: String,
    status: String,
    retryable: Boolean,
    reason: Option[String],
    links: Vector[ProposalOutcomeLink],
    notes: Vector[String],
    applicationId: Option[String],
    updatedAt: String
)

/** `200` of apply and reject. */
final case class ProposalOutcomeEnvelope(outcome: ProposalOutcomeResponse)

/** `409` of apply and reject when a decision (or an apply in flight) already exists: `code` is `PROPOSAL_ALREADY_DECIDED`. */
final case class ProposalDecidedResponse(code: String, message: String, outcome: ProposalOutcomeResponse)

/** `409` when a later proposal replaced this one: `code` is `PROPOSAL_REPLACED`. */
final case class ProposalReplacedResponse(code: String, message: String)

object ProposalOutcomeCodes {
  val AlreadyDecided = "PROPOSAL_ALREADY_DECIDED"
  val Replaced       = "PROPOSAL_REPLACED"
}

trait AssistantProposalOutcomeProtocol extends SprayJsonSupport with DefaultJsonProtocol {
  implicit val proposalOutcomeLinkFormat: RootJsonFormat[ProposalOutcomeLink]           = jsonFormat3(ProposalOutcomeLink.apply)
  implicit val proposalOutcomeResponseFormat: RootJsonFormat[ProposalOutcomeResponse]   = jsonFormat9(ProposalOutcomeResponse.apply)
  implicit val proposalOutcomeEnvelopeFormat: RootJsonFormat[ProposalOutcomeEnvelope]   = jsonFormat1(ProposalOutcomeEnvelope.apply)
  implicit val proposalDecidedResponseFormat: RootJsonFormat[ProposalDecidedResponse]   = jsonFormat3(ProposalDecidedResponse.apply)
  implicit val proposalReplacedResponseFormat: RootJsonFormat[ProposalReplacedResponse] = jsonFormat2(ProposalReplacedResponse.apply)
}
