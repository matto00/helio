package com.helio.api.protocols.assistant

import com.helio.api.protocols.assistant.AssistantProtocol
import com.helio.services.pipelines.OutputConfigValidation
import com.helio.services.proposals.ProposalPanelSupport
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-1976: the `examplesOf` helper of [[AssistantProposalToolSchemasSpec]], moved verbatim (`private` -> `protected`). */
trait AssistantProposalToolSchemasSupport { this: AnyWordSpec with Matchers with DefaultJsonProtocol =>

  protected def examplesOf(toolName: String): Vector[JsValue] =
    AssistantProtocol.assistantTools
      .find(_.name == toolName)
      .getOrElse(fail(s"no tool named '$toolName' in AssistantProtocol.assistantTools"))
      .inputSchema
      .asJsObject
      .fields
      .getOrElse("examples", fail(s"'$toolName' inputSchema carries no top-level 'examples' array"))
      .convertTo[Vector[JsValue]]
}
