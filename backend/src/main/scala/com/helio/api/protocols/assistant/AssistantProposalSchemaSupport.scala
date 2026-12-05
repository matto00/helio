package com.helio.api.protocols.assistant

import spray.json._

/** HEL-1983: the one helper every `AssistantProposal*Schemas` object shares, moved verbatim (`private` ->
 *  `private[assistant]`) out of `AssistantProposalToolSchemas`. */
private[assistant] object AssistantProposalSchemaSupport {

  def enumSchema(values: String*): JsObject =
    JsObject("type" -> JsString("string"), "enum" -> JsArray(values.map(JsString(_)).toVector))
}
