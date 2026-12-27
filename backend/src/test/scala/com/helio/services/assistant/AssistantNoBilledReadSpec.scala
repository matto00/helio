package com.helio.services.assistant

import com.helio.api.protocols.assistant.AssistantProtocol
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2288: the assistant's tools work from stored rows and schemas. None is handed a service that reads a stored source, so none can
 *  start a billed read without being asked. A new collaborator has to be added here, and be checked for a source read. */
class AssistantNoBilledReadSpec extends AnyWordSpec with Matchers {

  "the assistant's tool executor" should {
    "hold no service that previews or samples a stored source" in {
      val collaborators = classOf[AssistantToolExecutor].getConstructors.head.getParameterTypes.map(_.getSimpleName).toVector
      collaborators shouldBe Vector(
        "WorkspaceSearchService",
        "PanelCapabilityService",
        "DashboardProposalService",
        "PipelineProposalService",
        "CombinedProposalService",
        "PatchSetPreviewService",
        "SourceService",
        "AuthenticatedUser",
        "Set",
        "SavedHostLookup",
        "boolean",
        "SchemaUnits"
      )
    }

    "offer no tool that previews or samples" in {
      AssistantProtocol.assistantTools.map(_.name).toSet shouldBe
        Set("find", "get_resource", "test_connection", "propose_dashboard", "propose_pipeline", "propose_combined", "propose_patch_set")
    }
  }
}
