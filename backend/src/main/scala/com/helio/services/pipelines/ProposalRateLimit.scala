package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.ProposalRestApiConfig
import com.helio.api.protocols.sources.RestApiConfigPayload
import com.helio.services.ServiceError

/** HEL-597 and HEL-1012: a proposal REST root's `rateLimit`, `rowCap` and `maxResponseBytes`, checked with the same rules and message shape as `paginationProblem`. */
private[services] object ProposalRateLimit {
  def problem(cfg: ProposalRestApiConfig, address: String): Option[ServiceError] =
    {
      val payload = ProposalRestApiConfig.toRestApiConfigPayload(cfg)
      RestApiConfigPayload.validateRateLimit(payload).flatMap(_ => RestApiConfigPayload.validateLimits(payload)).left.toOption.map(msg => ServiceError.BadRequest(s"$address.config: $msg"))
    }
}
