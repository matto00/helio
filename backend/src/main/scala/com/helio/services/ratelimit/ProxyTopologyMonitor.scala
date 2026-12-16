package com.helio.services.ratelimit

import com.helio.domain.util.Clock

import java.time.{Duration, Instant}

/** Sink of the monitor's lines (a spec captures them; production binds slf4j). */
trait TopologyLog {
  def info(message: String): Unit
  def warn(message: String): Unit
  def error(message: String): Unit
}

/** Detects a wrong trusted-hop count in a running service (HEL-837 D5), per instance, from counts alone: no address is
 *  ever kept or logged.
 *
 *  A caller can only ADD entries to `X-Forwarded-For`, so the real chain length is a floor no caller can go below. Every
 *  `/api` request reports its chain length. A window closes on the first request after ten minutes AND twenty requests.
 *  Lines:
 *   - a chain SHORTER than configured: ERROR at once (the count is too high, or the proxy sends none), at most once per ten minutes;
 *   - a trusted entry that cannot be used (T7): ERROR, same throttle, and the request never counts as a match;
 *   - the FIRST chain LONGER than configured on an instance that has not yet seen one of exactly N: WARN at once;
 *   - at window close: ERROR when at least half the window was longer (a proxy was added), else INFO "confirmed" if the
 *     window was clean (no shorter chain, no unusable entry);
 *   - INFO "confirmed" on the first request of exactly N entries.
 *  A confirmed line never cancels an error: a padded request can have exactly N entries while Google sends none. */
final class ProxyTopologyMonitor(
    hops: Int,
    clock: Clock,
    log: TopologyLog,
    limitedSinceLastWindow: () => Long = () => 0L
) {
  import ProxyTopologyMonitor._

  private var windowStart: Instant = clock.now()
  private var requests: Int        = 0
  private var longer: Int          = 0
  private var shortest: Int        = Int.MaxValue
  private var longest: Int         = 0
  private var shorterSeen: Boolean = false
  private var unusableSeen: Boolean = false
  private var unresolved: Map[String, Int] = Map.empty

  private var seenExact: Boolean    = false
  private var warnedLonger: Boolean = false
  private var lastShortError: Option[Instant]    = None
  private var lastUnusableError: Option[Instant] = None

  /** Reports one `/api` request: its chain length and how the address resolved. */
  def observe(chainLength: Int, resolution: IpResolution): Unit = synchronized {
    val now = clock.now()
    if (windowDue(now)) closeWindow(now)

    requests += 1
    shortest = math.min(shortest, chainLength)
    longest = math.max(longest, chainLength)
    if (chainLength > hops) longer += 1

    resolution match {
      case IpResolution.Unresolved(reason, true) => unresolved = unresolved.updated(reason, unresolved.getOrElse(reason, 0) + 1)
      case _                                    => ()
    }

    if (chainLength < hops) {
      shorterSeen = true
      if (due(lastShortError, now)) {
        lastShortError = Some(now)
        log.error(
          s"Client address topology: the X-Forwarded-For chain is shorter than $ConfigVariable ($counts). The count is too high, " +
            "or the proxy sends no such header. Requests with no usable address are not limited by address."
        )
      }
    } else {
      val usable = resolution match {
        case IpResolution.Unresolved(_, true) => false
        case _                                => true
      }
      if (!usable) {
        unusableSeen = true
        if (due(lastUnusableError, now)) {
          lastUnusableError = Some(now)
          log.error(
            s"Client address topology: the trusted X-Forwarded-For entry is not a public address ($counts, unresolved=$unresolvedText). " +
              "The count may be wrong. Such requests are not limited by address."
          )
        }
      }
      if (chainLength == hops && usable && !seenExact) {
        seenExact = true
        log.info(s"Client address topology confirmed: first request with exactly $hops entries (configured=$hops)")
      }
      if (chainLength > hops && !seenExact && !warnedLonger) {
        warnedLonger = true
        log.warn(
          s"Client address topology: first request with more entries than $ConfigVariable (configured=$hops longest=$chainLength). " +
            "A proxy may have been added, or one request was padded."
        )
      }
    }
  }

  private def windowDue(now: Instant): Boolean =
    requests >= WindowRequests && !now.isBefore(windowStart.plus(Duration.ofMinutes(WindowMinutes.toLong)))

  private def closeWindow(now: Instant): Unit = {
    val limited = limitedSinceLastWindow()
    if (longer * 2 >= requests) {
      log.error(
        s"Client address topology: at least half of the last $requests requests carried more entries than $ConfigVariable " +
          s"($counts limited=$limited). A proxy was added (a load balancer adds two); a flood of padded requests looks the same."
      )
    } else if (!shorterSeen && !unusableSeen) {
      log.info(s"Client address topology confirmed ($counts limited=$limited)")
    }
    windowStart = now
    requests = 0; longer = 0; shortest = Int.MaxValue; longest = 0
    shorterSeen = false; unusableSeen = false; unresolved = Map.empty
  }

  private def due(last: Option[Instant], now: Instant): Boolean =
    last.forall(t => !now.isBefore(t.plus(Duration.ofMinutes(WindowMinutes.toLong))))

  private def counts: String =
    s"configured=$hops shortest=${if (shortest == Int.MaxValue) 0 else shortest} longest=$longest requests=$requests longer=$longer"

  private def unresolvedText: String =
    if (unresolved.isEmpty) "none" else unresolved.toSeq.sortBy(_._1).map { case (k, v) => s"$k:$v" }.mkString(",")
}

object ProxyTopologyMonitor {
  val WindowMinutes: Int  = 10
  val WindowRequests: Int = 20
  private val ConfigVariable: String = ClientIpSource.HopsVariable
}
