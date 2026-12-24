package com.helio.domain.connectors

import scala.concurrent.duration._

/** The one time limit of an unpaged run read across its retries: `total`, counted from its first request (that request's host lookup included,
 *  the wait for shared capacity before it excluded) and covering every later request, retry wait and capacity wait. `nowMillis` is the retry
 *  clock. */
private[connectors] final class ReadTimeLimit(total: FiniteDuration, nowMillis: () => Long) {

  @volatile private var deadlineAt = -1L

  /** Called as each request is sent, with the time its host lookup took; only the first call starts the clock. */
  def requestSent(lookup: FiniteDuration): Unit =
    if (deadlineAt < 0) deadlineAt = nowMillis() + total.toMillis - lookup.toMillis

  def left: FiniteDuration =
    if (deadlineAt < 0) total else math.max(0L, deadlineAt - nowMillis()).millis
}
