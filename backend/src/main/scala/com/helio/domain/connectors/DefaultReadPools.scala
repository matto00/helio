package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits

import java.util.concurrent.{Executors, ScheduledExecutorService, ThreadFactory, TimeUnit}
import scala.collection.mutable
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}

/** One pending or granted acquisition: `future` completes `true` when granted and `false` on a timeout or a [[cancel]]. A caller whose
 *  future completed `true` owns the weight and must release it exactly once. */
final class Acquisition(val future: Future[Boolean], cancelFn: () => Unit) {
  def cancel(): Unit = cancelFn()
}

object Acquisition {
  val granted: Acquisition = new Acquisition(Future.successful(true), () => ())
}

/** HEL-1961 D4/D4a: a per-instance pool of `capacity` weight units for default-limit REST reads. A reservation that fits the free
 *  capacity is granted at once, even while a larger one waits (no head-of-line blocking); one that does not fit waits (as a `Future`,
 *  parking no thread) up to `maxWait`, is re-checked in arrival order on every release, and fails (`false`) on timeout. A waiter can be
 *  cancelled. Siblings of [[LargeReadGate]], which is untouched. */
class WeightedReadPool(val capacity: Long) {

  private final class Waiter(val weight: Long, val promise: Promise[Boolean])

  private val lock    = new Object
  private var used    = 0L
  private val waiters = mutable.ArrayBuffer.empty[Waiter]

  def acquire(weight: Long, maxWait: FiniteDuration): Acquisition = {
    require(weight >= 0 && weight <= capacity, s"weight $weight is outside the pool capacity $capacity")
    lock.synchronized {
      if (used + weight <= capacity) { used += weight; Acquisition.granted }
      else {
        val waiter = new Waiter(weight, Promise[Boolean]())
        waiters += waiter
        val drop = () => { lock.synchronized(waiters -= waiter); waiter.promise.trySuccess(false); () }
        if (maxWait <= Duration.Zero) { drop(); new Acquisition(waiter.promise.future, () => ()) }
        else {
          val timeout = WeightedReadPool.timer.schedule(new Runnable { def run(): Unit = drop() }, maxWait.toMillis, TimeUnit.MILLISECONDS)
          waiter.promise.future.onComplete(_ => timeout.cancel(false))(ExecutionContext.parasitic)
          new Acquisition(waiter.promise.future, drop)
        }
      }
    }
  }

  def release(weight: Long): Unit = {
    val granted = lock.synchronized {
      used -= weight
      val handed = mutable.ArrayBuffer.empty[Waiter]
      val it     = waiters.iterator
      while (it.hasNext) {
        val w = it.next()
        if (used + w.weight <= capacity) { used += w.weight; handed += w }
      }
      waiters --= handed
      handed
    }
    granted.foreach { w =>
      // A waiter that timed out between the grant and here lost the race: hand its weight back.
      if (!w.promise.trySuccess(true)) release(w.weight)
    }
  }

  /** Capacity currently in use (granted, not released); for tests. */
  def inUse: Long = lock.synchronized(used)

  /** Reservations still waiting; for tests. */
  def waiting: Int = lock.synchronized(waiters.size)
}

object WeightedReadPool {
  val timer: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(new ThreadFactory {
    def newThread(r: Runnable): Thread = { val t = new Thread(r, "default-read-pool-timeout"); t.setDaemon(true); t }
  })
}

/** HEL-1961 D4a: at most `slots` default-limit requests in flight per principal (the connector owner, or the ephemeral caller). A principal
 *  at its cap waits on its own queue, holding nothing and taking no pool capacity; its entry is removed when its count returns to zero with
 *  an empty queue. One lock covers every count, so a principal never holds more than `slots`. */
class PrincipalSlots(val slots: Int = SourceReadLimits.PerPrincipalSlots) {

  private final class Entry { var count = 0; val queue = mutable.ArrayBuffer.empty[Promise[Boolean]] }

  private val lock    = new Object
  private val entries = mutable.HashMap.empty[String, Entry]

  def acquire(principal: String, maxWait: FiniteDuration): Acquisition = lock.synchronized {
    val e = entries.getOrElseUpdate(principal, new Entry)
    if (e.count < slots) { e.count += 1; Acquisition.granted }
    else {
      val waiter = Promise[Boolean]()
      e.queue += waiter
      val drop = () => {
        lock.synchronized { entries.get(principal).foreach(en => en.queue -= waiter) }
        waiter.trySuccess(false); ()
      }
      if (maxWait <= Duration.Zero) { drop(); new Acquisition(waiter.future, () => ()) }
      else {
        val timeout = WeightedReadPool.timer.schedule(new Runnable { def run(): Unit = drop() }, maxWait.toMillis, TimeUnit.MILLISECONDS)
        waiter.future.onComplete(_ => timeout.cancel(false))(ExecutionContext.parasitic)
        new Acquisition(waiter.future, drop)
      }
    }
  }

  def release(principal: String): Unit = {
    val next = lock.synchronized {
      entries.get(principal).flatMap { e =>
        val handed = if (e.queue.nonEmpty) Some(e.queue.remove(0)) else None
        if (handed.isEmpty) { e.count -= 1; if (e.count <= 0 && e.queue.isEmpty) entries.remove(principal) }
        handed
      }
    }
    // A waiter that timed out between the hand-over and here lost the race: the slot it was given goes to the next one.
    next.foreach(p => if (!p.trySuccess(true)) release(principal))
  }

  /** Slots a principal currently holds (0 when it has no entry); for tests. */
  def held(principal: String): Int = lock.synchronized(entries.get(principal).map(_.count).getOrElse(0))

  /** Waiters queued for a principal; for tests. */
  def queued(principal: String): Int = lock.synchronized(entries.get(principal).map(_.queue.size).getOrElse(0))

  /** Principals with an entry; for tests of map hygiene. */
  def principalsTracked: Int = lock.synchronized(entries.size)
}

/** The three per-instance structures every default-limit read goes through. Production shares [[DefaultReadPools.shared]]; a test injects its own. */
final class DefaultReadPools(
    val body: WeightedReadPool = new WeightedReadPool(SourceReadLimits.DefaultReadBodyPoolBytes),
    val parse: WeightedReadPool = new WeightedReadPool(SourceReadLimits.DefaultReadPoolBytes),
    val slots: PrincipalSlots = new PrincipalSlots(),
    val acquireTimeout: FiniteDuration = 30.seconds,
    // D3: the parse-heap estimate above which a page is refused before it is decoded; a test injects a small one.
    val budgetBytes: Long = SourceReadLimits.DefaultReadBudgetBytes
)

object DefaultReadPools {
  lazy val shared: DefaultReadPools = new DefaultReadPools()
}
