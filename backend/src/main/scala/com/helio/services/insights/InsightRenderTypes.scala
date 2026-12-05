package com.helio.services.insights

import com.helio.domain.insights._
import slick.jdbc.PostgresProfile.api._

import java.time.{Duration => JDuration, Instant}
import scala.concurrent.duration._
import scala.concurrent.Future
import scala.jdk.CollectionConverters._

/** Tunables, each overridable by a test. `timeout` bounds one render (send plus its single validator retry). */
final case class InsightRenderConfig(
    timeout: FiniteDuration = 30.seconds,
    throttle: JDuration = JDuration.ofHours(1),
    overlapGrace: JDuration = JDuration.ofMinutes(10),
    maxModelCallsPerPass: Int = 10,
    bucketSeconds: Long = 900L,
    dailyHourUtc: Int = 6
)

/** `started` is false when a render of that Output was already in flight in this process. */
final case class InsightRefreshAccepted(outputId: String, started: Boolean)

/** What the scheduler tick starts; kept a trait so the scheduler test can hand it a failing one. */
trait InsightTickPass {
  def tickPass(now: Instant): Future[Unit]
}
