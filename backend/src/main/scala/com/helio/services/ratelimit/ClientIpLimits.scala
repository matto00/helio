package com.helio.services.ratelimit

import com.helio.domain.util.Clock

import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import scala.jdk.CollectionConverters._

/** The framework-free core of per-address limiting (HEL-837 D3-D5): resolves the client from raw request facts, keeps one
 *  bounded limiter per policy and feeds the topology monitor. `ClientIpRateLimiter` adapts it to Pekko directives. */
final class ClientIpLimits(source: ClientIpSource, clock: Clock, log: TopologyLog) {

  private val limiters = new ConcurrentHashMap[String, BoundedRateLimiter]()
  private val warnedAt = new ConcurrentHashMap[String, java.lang.Long]()

  private val monitor: Option[ProxyTopologyMonitor] = source match {
    case ClientIpSource.Forwarded(hops) => Some(new ProxyTopologyMonitor(hops, clock, log, () => drainLimited()))
    case _                              => None
  }

  private def limiterFor(policy: IpLimitPolicy): BoundedRateLimiter =
    limiters.computeIfAbsent(policy.name, _ => new BoundedRateLimiter(clock))

  private def drainLimited(): Long = limiters.values().asScala.map(_.drainFirstRefusals()).sum

  /** Counts one request against `policy` for its client; a request with no usable address is never limited. */
  def check(policy: IpLimitPolicy, xffLines: Seq[String], peer: Option[InetAddress]): RateLimitResult =
    ClientIpResolver.resolve(source, xffLines, peer) match {
      case IpResolution.Resolved(key) =>
        limiterFor(policy).tryAcquireWithWide(key.primary, key.wide, policy.limit, policy.windowSeconds) match {
          case exceeded: RateLimitResult.Exceeded =>
            warnOncePerWindow(policy)
            exceeded
          case allowed => allowed
        }
      case _ => RateLimitResult.Allowed
    }

  /** HEL-2271: the client's WIDE key (IPv4 address, IPv6 /48), so one network cannot take many shares of a cap. Every request with no
   *  usable address shares one entry. */
  def networkOf(xffLines: Seq[String], peer: Option[InetAddress]): String =
    ClientIpResolver.resolve(source, xffLines, peer) match {
      case IpResolution.Resolved(key) => key.wide.getOrElse(key.primary)
      case _                          => "unresolved"
    }

  /** Reports the chain of one `/api` request to the monitor (forwarded mode only). */
  def observe(xffLines: Seq[String], peer: Option[InetAddress]): Unit =
    monitor.foreach(_.observe(ClientIpResolver.chainLength(xffLines), ClientIpResolver.resolve(source, xffLines, peer)))

  def sweep(): Unit = limiters.values().asScala.foreach(_.sweep())

  /** How many address keys are held right now (a count, never the keys). */
  def storedKeys: Int = limiters.values().asScala.map(_.size).sum

  private def warnOncePerWindow(policy: IpLimitPolicy): Unit = {
    val now = clock.now().getEpochSecond
    val prev = Option(warnedAt.get(policy.name)).map(_.longValue).getOrElse(Long.MinValue)
    if (prev == Long.MinValue || now - prev >= policy.windowSeconds) {
      warnedAt.put(policy.name, now)
      log.warn(s"Address limit '${policy.name}' refused its first request of a window")
    }
  }
}

object ClientIpLimits {
  /** Never limits and never observes: the default of a spec fixture that builds a route class by hand. */
  def disabled(clock: Clock): ClientIpLimits = new ClientIpLimits(ClientIpSource.Disabled, clock, NoLog)

  object NoLog extends TopologyLog {
    def info(message: String): Unit = ()
    def warn(message: String): Unit = ()
    def error(message: String): Unit = ()
  }
}
