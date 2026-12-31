package com.helio.api.protocols.pipelines

import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import spray.json._

/** `GET /api/pipeline-schedules/live-limits` (HEL-2258), contract `schemas/pipelines/live-schedule-limits.schema.json`. */
final case class LiveScheduleLimitsResponse(minIntervalSeconds: Long, maxLive: Int, usedLive: Int)

object LiveScheduleLimitsResponse extends SprayJsonSupport with DefaultJsonProtocol {
  implicit val liveScheduleLimitsResponseFormat: RootJsonFormat[LiveScheduleLimitsResponse] =
    jsonFormat3(LiveScheduleLimitsResponse.apply)
}
