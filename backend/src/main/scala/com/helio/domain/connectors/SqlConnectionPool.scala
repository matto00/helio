package com.helio.domain.connectors

import java.sql.Connection
import java.util.ArrayDeque
import scala.collection.mutable.ListBuffer
import scala.concurrent.duration._
import scala.util.Try

/** HEL-534 design D5: everything a pool retains is bounded by these. Tests inject smaller values. */
final case class SqlPoolBounds(
    maxIdlePerPool: Int = 2,
    idleTimeout: FiniteDuration = 5.minutes,
    maxLifetime: FiniteDuration = 30.minutes,
    poolIdleTimeout: FiniteDuration = 10.minutes,
    maxPools: Int = 64
)

/** A physical connection and when it was opened (its lifetime clock). */
final case class PooledConnection(conn: Connection, createdAt: Long)

/** HEL-534 design D1/D5: the idle store of ONE saved source (and one credential fingerprint). It only stores: it never
 *  connects and never resets. The deque, closed flag and last-borrow time are guarded by one lock, and no I/O (close) runs
 *  while holding it. */
private[connectors] final class SqlConnectionPool(val fingerprint: String, bounds: SqlPoolBounds, clock: () => Long) {

  private final case class Idle(pooled: PooledConnection, returnedAt: Long)

  private val lock                = new Object
  private val idle                = new ArrayDeque[Idle]()
  private var closed              = false
  private var lastBorrowAt: Long  = clock()

  def touch(): Unit = lock.synchronized { lastBorrowAt = clock() }

  def isClosed: Boolean = lock.synchronized(closed)

  def idleCount: Int = lock.synchronized(idle.size)

  def expired(p: PooledConnection, returnedAt: Long, now: Long): Boolean =
    now - p.createdAt >= bounds.maxLifetime.toMillis || now - returnedAt >= bounds.idleTimeout.toMillis

  def lifetimeOver(p: PooledConnection): Boolean = clock() - p.createdAt >= bounds.maxLifetime.toMillis

  /** The most recently returned usable idle connection (expired and already-closed ones are closed and skipped). */
  def takeIdle(): Option[PooledConnection] = {
    val now    = clock()
    val doomed = ListBuffer.empty[PooledConnection]
    var taken: Option[PooledConnection] = None
    lock.synchronized {
      while (taken.isEmpty && !idle.isEmpty) {
        val e = idle.pollLast()
        if (expired(e.pooled, e.returnedAt, now)) doomed += e.pooled else taken = Some(e.pooled)
      }
    }
    doomed.foreach(d => SqlConnectionPool.closeQuietly(d.conn))
    taken.filter { p =>
      val alive = Try(!p.conn.isClosed).getOrElse(false)
      if (!alive) SqlConnectionPool.closeQuietly(p.conn)
      alive
    }
  }

  /** Keep `p` idle. False (the caller closes it) when the pool is closed, the deque is full or the lifetime is over. */
  def giveBack(p: PooledConnection): Boolean = lock.synchronized {
    if (closed || idle.size >= bounds.maxIdlePerPool || lifetimeOver(p)) false
    else { idle.addLast(Idle(p, clock())); true }
  }

  /** Close what is past its idle timeout or lifetime; true when the whole pool has had no borrow for `poolIdleTimeout`. */
  def sweep(): Boolean = {
    val now    = clock()
    val doomed = ListBuffer.empty[PooledConnection]
    val pastPoolIdle = lock.synchronized {
      val it = idle.iterator()
      while (it.hasNext) { val e = it.next(); if (expired(e.pooled, e.returnedAt, now)) { it.remove(); doomed += e.pooled } }
      now - lastBorrowAt >= bounds.poolIdleTimeout.toMillis
    }
    doomed.foreach(d => SqlConnectionPool.closeQuietly(d.conn))
    pastPoolIdle
  }

  def lastBorrow: Long = lock.synchronized(lastBorrowAt)

  /** Close every idle connection and refuse every later return (an in-flight connection is closed when it comes back). */
  def close(): Unit = {
    val all = lock.synchronized {
      closed = true
      val buf = ListBuffer.empty[PooledConnection]
      while (!idle.isEmpty) buf += idle.pollLast().pooled
      buf
    }
    all.foreach(p => SqlConnectionPool.closeQuietly(p.conn))
  }
}

private[connectors] object SqlConnectionPool {
  def closeQuietly(c: Connection): Unit = { Try(c.close()); () }
}
