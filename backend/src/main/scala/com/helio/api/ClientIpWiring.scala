package com.helio.api

import com.helio.api.http.ClientIpRateLimiter
import com.helio.domain.util.Clock
import com.helio.services.ratelimit.{ClientIpLimits, ClientIpSource, IpRateLimitConfig, TopologyLog}
import org.apache.pekko.actor.typed.ActorSystem
import org.slf4j.Logger

import scala.concurrent.duration._

/** HEL-837: the per-address limiter of one service, built from an env map passed in (a spec never touches the process
 *  environment). Logs the start-up decision once; the expired-window sweep runs on the actor system's scheduler, so it
 *  ends with the system and needs no traffic. */
private[api] final class ClientIpWiring(
    env: Map[String, String],
    generalWindowSeconds: Int,
    clock: Clock,
    topologyLog: TopologyLog,
    log: Logger,
    sweepInterval: FiniteDuration = ClientIpWiring.SweepInterval
)(implicit system: ActorSystem[_]) {

  private val decision = ClientIpSource.fromEnv(env)
  decision.notes.foreach(n => if (n.isError) log.error(n.text) else log.warn(n.text))

  val config: IpRateLimitConfig = IpRateLimitConfig.fromEnv(env, generalWindowSeconds, log.warn(_))
  val limiter: ClientIpRateLimiter = new ClientIpRateLimiter(new ClientIpLimits(decision.source, clock, topologyLog))

  system.scheduler.scheduleWithFixedDelay(sweepInterval, sweepInterval)(() => limiter.sweep())(system.executionContext)
}

private[api] object ClientIpWiring {
  val SweepInterval: FiniteDuration = 60.seconds

  /** The production sink: the monitor's lines go to the service log. */
  def slf4jLog(log: Logger): TopologyLog = new TopologyLog {
    def info(message: String): Unit = log.info(message)
    def warn(message: String): Unit = log.warn(message)
    def error(message: String): Unit = log.error(message)
  }
}
