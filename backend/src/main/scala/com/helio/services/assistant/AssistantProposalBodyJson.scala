package com.helio.services.assistant

import com.helio.api.protocols.patchsets.PatchSetProtocol
import com.helio.api.protocols.pipelines.PipelineProposalProtocol
import com.helio.api.protocols.proposals.{CombinedProposalProtocol, DashboardProposalProtocol}

/** Spray-JSON import surface for [[AssistantProposalOutcomeService]]: the same formats the kind's own route decodes its body with,
 *  so a body the apply route accepts is a body the proposal route accepts (mirrors `CombinedProposalServiceJson`). */
private[assistant] object AssistantProposalBodyJson
    extends DashboardProposalProtocol
    with PipelineProposalProtocol
    with CombinedProposalProtocol
    with PatchSetProtocol
