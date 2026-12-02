package com.helio.services.sources

import com.helio.api.protocols.sources.RestApiConfigPayload
import com.helio.domain.model.{EphemeralRestConfig, RestApiConfig}

/** `SourceService`'s bare-url infer/test carrier, moved out unchanged in behaviour (HEL-597). */
private[sources] object RestEphemeral {
  // HEL-826 task 2.3b: belt-and-braces guard mirroring the connectorId path's create-time
  // check (2.3) — the structural guard is buildEphemeralRequest (3.3), this is additive UX.
  def from(payload: RestApiConfigPayload): Either[String, EphemeralRestConfig] = {
    val method = payload.method.getOrElse("GET")
    val body   = payload.body
    // HEL-1013 / HEL-597: pagination and rateLimit are validated like create, then dropped -- the ephemeral path never follows pages.
    RestApiConfigPayload.validateTuning(payload).flatMap(_ => RestApiConfig.rejectBodyOnSafeMethod(method, body)).map { _ =>
      EphemeralRestConfig(
        url             = payload.url.getOrElse(""),
        method          = method,
        headers         = payload.headers.getOrElse(Map.empty),
        body            = body,
        bodyContentType = payload.bodyContentType,
        rootSelector    = payload.rootSelector
      )
    }
  }
}
