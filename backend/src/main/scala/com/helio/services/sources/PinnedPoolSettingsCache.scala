package com.helio.services.sources

import com.helio.infrastructure.http.OutboundClientSettings
import org.apache.pekko.actor.{ActorSystem => ClassicSystem, ExtendedActorSystem, Extension, ExtensionId, ExtensionIdProvider}
import org.apache.pekko.http.scaladsl.settings.{ClientConnectionSettings, ConnectionPoolSettings}

import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import scala.collection.mutable
import scala.concurrent.duration._

/** HEL-1254: the per-ActorSystem registry of pinned connections, keyed by the validated [[InetAddress]] — never the hostname.
 *
 *  Pekko HTTP keys its host-connection pools on the settings object, and a `ClientTransport.withCustomResolver` transport compares by lambda
 *  reference, so freshly built settings never match an existing pool: every request would get a brand-new pool and TCP connection. Reusing a
 *  [[PinnedLane]] reuses its pool and connection.
 *
 *  Pinning hazard: a lane's transport connects only to the address it was built for. Keying by address means a lookup can only ever route a
 *  request to an address that was validated for that request; keying by hostname would send a request validated to B over a connection pinned
 *  to A (the DNS-rebinding hole HEL-215/879 closed). Validation is never cached — callers run `validateAndResolve` first and look up with its
 *  result.
 *
 *  A lane is checked out by one request at a time and given back only when its response body was read to its end. There is no cap on the
 *  number of lanes to one address: a request never waits for another one's connection.
 *
 *  Bounded: distinct addresses are caller-influenced, so both the settings and the idle lanes are cleared on overflow. A miss only costs a new
 *  pool, never correctness; an evicted pool is orphaned until Pekko's own idle timeout (30s) shuts it down. */
final class PinnedPoolSettingsCache(system: ClassicSystem) extends Extension {
  import PinnedPoolSettingsCache._

  private val cache     = new ConcurrentHashMap[InetAddress, ConnectionPoolSettings]()
  private val idle      = mutable.HashMap.empty[InetAddress, List[PinnedLane]]
  private var idleCount = 0

  /** The pinned settings themselves, with no lane: for a caller that opens its own connections. */
  def settingsFor(address: InetAddress): ConnectionPoolSettings = {
    if (cache.size() >= MaxEntries) cache.clear()
    cache.computeIfAbsent(address, a => build(system, a))
  }

  /** The most recently used idle lane to `address`, or a new one. The caller owns it until [[giveBack]] or [[PinnedLane.drop]]. */
  def checkOut(address: InetAddress): PinnedLane = {
    val reused = synchronized {
      idle.get(address).map { lanes =>
        idleCount -= 1
        if (lanes.tail.isEmpty) idle.remove(address) else idle.update(address, lanes.tail)
        lanes.head
      }
    }
    reused.getOrElse(new PinnedLane(address, settingsFor(address)))
  }

  def giveBack(lane: PinnedLane): Unit = synchronized {
    if (!lane.isDropped) {
      if (idleCount >= MaxEntries) { idle.clear(); idleCount = 0 }
      idle.update(lane.address, lane :: idle.getOrElse(lane.address, Nil))
      idleCount += 1
    }
  }
}

object PinnedPoolSettingsCache extends ExtensionId[PinnedPoolSettingsCache] with ExtensionIdProvider {
  val MaxEntries = 256

  // Pekko requires maxOpenRequests to be a power of two.
  private val MaxConnections = 16
  private val MaxOpenRequests = 256

  // Below common server keep-alive defaults (Node/Apache ~5s): a reused idle connection the server
  // already closed fails a non-idempotent request (REST POST), which Pekko does not retry.
  private val KeepAliveTimeout = 4.seconds

  override def lookup: ExtensionId[_ <: Extension] = PinnedPoolSettingsCache

  override def createExtension(system: ExtendedActorSystem): PinnedPoolSettingsCache =
    new PinnedPoolSettingsCache(system)

  private def build(system: ClassicSystem, address: InetAddress): ConnectionPoolSettings =
    ConnectionPoolSettings(system)
      .withConnectionSettings(
        // HEL-595: outbound replies are never quoted in the log (see `OutboundClientSettings`). `GuardedObjectFetch` takes its connection settings from here too.
        OutboundClientSettings.quiet(ClientConnectionSettings(system))
          .withConnectingTimeout(10.seconds)
          .withIdleTimeout(30.seconds)
      )
      .withMaxConnections(MaxConnections)
      .withMaxOpenRequests(MaxOpenRequests)
      .withKeepAliveTimeout(KeepAliveTimeout)
      .withTransport(ContentSourceSupport.pinnedTransport(address))
}
