package com.helio.services.sources.signing

import com.helio.domain.connectors.{PrincipalSlots, WeightedReadPool}

import java.util.concurrent.atomic.AtomicBoolean
import scala.collection.mutable
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}

/** HEL-2271 (design D4, D4a): the memory and time a signed delivery may take before it is stored, apart from every other read's. The instance
 *  holds at most `bytes.capacity`. While a sender is UNKNOWN, its client network (IPv4 address, IPv6 /48) reads at most `slots.slots` bodies
 *  at once. A signing service sends every owner's deliveries from the same few networks, so a verified body gives its network slot back and is
 *  counted against its OWNER instead, at most [[ownerCap]] bytes, until the shared read reservation takes it over. */
final class UnverifiedBodyPool(
    val bytes: WeightedReadPool = new WeightedReadPool(UnverifiedBodyPool.TotalBytes),
    val slots: PrincipalSlots = new PrincipalSlots(UnverifiedBodyPool.BodiesPerNetwork),
    val maxWait: FiniteDuration = 1.second,
    val readDeadline: FiniteDuration = 5.seconds
) {

  /** What one owner's verified bodies may hold at once: a quarter of the pool. */
  val ownerCap: Long = bytes.capacity / 4

  private val owners = mutable.HashMap.empty[String, Long]

  def ownerHeld(owner: String): Long = owners.synchronized(owners.getOrElse(owner, 0L))

  private[signing] def claim(owner: String, weight: Long): Boolean =
    owners.synchronized {
      val next = owners.getOrElse(owner, 0L) + weight
      next <= ownerCap && { owners.update(owner, next); true }
    }

  private[signing] def unclaim(owner: String, weight: Long): Unit =
    owners.synchronized {
      val next = owners.getOrElse(owner, 0L) - weight
      if (next > 0) owners.update(owner, next) else owners.remove(owner)
      ()
    }

  /** A network slot and the least reservation, under one wait; `None` when neither could be had in time. */
  def admit(network: String)(implicit ec: ExecutionContext): Future[Option[UnverifiedHold]] = {
    val deadline = maxWait.fromNow
    slots.acquire(network, maxWait).future.flatMap {
      case false => Future.successful(None)
      case true =>
        bytes.acquire(UnverifiedBodyPool.InitialBytes.toLong, deadline.timeLeft max Duration.Zero).future.map {
          case true => Some(new UnverifiedHold(this, network, UnverifiedBodyPool.InitialBytes.toLong))
          case false =>
            slots.release(network)
            None
        }
    }
  }
}

/** What one admitted body holds: its network slot, its bytes and, once verified, its share of its owner's cap. Each is given back once;
 *  [[release]] gives back whatever is still held. */
final class UnverifiedHold(pool: UnverifiedBodyPool, network: String, initial: Long) {
  private var held                             = initial
  private var claimed: Option[(String, Long)] = None
  private val released                         = new AtomicBoolean(false)
  private val slotReleased                     = new AtomicBoolean(false)

  /** More weight at once or not at all (never queues), so a reader that already holds bytes cannot wait on others. */
  def reserve(n: Long): Boolean = synchronized {
    !released.get && pool.bytes.tryGrow(n) && { held += n; true }
  }

  def unreserve(n: Long): Unit = synchronized {
    if (!released.get) { held -= n; pool.bytes.release(n) }
  }

  /** The sender is known: the network's slot goes to the next unknown one. The bytes stay held. */
  def releaseSlot(): Unit =
    if (slotReleased.compareAndSet(false, true)) pool.slots.release(network)

  /** Counts the bytes now held against `owner`; `false`, with nothing counted, when that would pass the owner's cap. */
  def claimFor(owner: String): Boolean = synchronized {
    claimed.isDefined || (!released.get && pool.claim(owner, held) && { claimed = Some(owner -> held); true })
  }

  def release(): Unit = {
    releaseSlot()
    if (released.compareAndSet(false, true)) synchronized {
      pool.bytes.release(held)
      claimed.foreach { case (owner, weight) => pool.unclaim(owner, weight) }
    }
  }
}

object UnverifiedBodyPool {
  val TotalBytes: Long      = 32L * 1024 * 1024
  val BodiesPerNetwork: Int = 4
  val InitialBytes: Int     = 64 * 1024

  lazy val shared: UnverifiedBodyPool = new UnverifiedBodyPool()
}
