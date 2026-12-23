package com.helio.testsupport

import com.helio.domain.connectors.{Acquisition, PrincipalSlots, SchemaUnits, WeightedReadPool}
import com.helio.domain.engine.SourceReadLimits

import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.Future
import scala.concurrent.duration.FiniteDuration

/** HEL-2215 task 3.5: a rows pool that remembers how much was ever in use at once, so a route spec can assert that the schema unit INJECTED into the
 *  route (and not a fallback over the shared production pool) was the one charged: `peak` stays 0 on a pool nobody charged. `limit` can be lowered
 *  per test (a route is built once, with one pool): a grant that would take the pool past it is refused at once, like a full pool, and counted in
 *  `refusals`, because a route may answer a refused charge with a 2xx (a created source keeps its `fetchError`), so the status alone proves nothing. */
final class RecordingRowsPool(capacity: Long = SourceReadLimits.SourceRowsPoolBytes) extends WeightedReadPool(capacity) {
  @volatile private var high = 0L
  @volatile private var cap  = capacity
  private val lock           = new Object
  private val refused        = new AtomicInteger(0)

  private def note(): Unit = lock.synchronized { high = math.max(high, inUse) }

  /** The most this pool had in use at once. */
  def peak: Long = high

  /** Grants this pool refused since the last [[resetPeak]]. */
  def refusals: Int = refused.get()

  /** Forgets the peak and the refusals so far (the next assertion is about the next request only). */
  def resetPeak(): Unit = lock.synchronized { high = inUse; refused.set(0) }

  /** Sets the effective capacity (never above the real one); `None` restores it. */
  def limitTo(bytes: Option[Long]): Unit = { cap = bytes.fold(capacity)(math.min(_, capacity)) }

  override def acquire(weight: Long, maxWait: FiniteDuration): Acquisition =
    if (inUse + weight > cap) { refused.incrementAndGet(); new Acquisition(Future.successful(false), () => ()) }
    else { val a = super.acquire(weight, maxWait); note(); a }

  override def tryGrow(weight: Long): Boolean =
    if (inUse + weight > cap) { refused.incrementAndGet(); false }
    else { val ok = super.tryGrow(weight); note(); ok }

  /** Schema units over this pool, with generous per-user slots. */
  def units(slots: Int = 1000): SchemaUnits = new SchemaUnits(this, new PrincipalSlots(slots))
}
