package com.helio.domain.connectors

import java.net.InetAddress
import java.util.concurrent.{ScheduledThreadPoolExecutor, ThreadFactory, TimeUnit}
import scala.concurrent.duration._
import scala.util.Try

/** HEL-2256: a connection was not open when its deadline passed. The text holds the limit only: no host, user or driver text. */
final class SqlConnectDeadlineException(val limit: FiniteDuration) extends RuntimeException(s"SQL connection deadline of $limit passed")

/** HEL-2256: the one deadline of an attempt to open a SQL connection: host lookup, TCP connect, TLS and login. It covers nothing on a
 *  connection that is already open, and leaves no timeout on one.
 *
 *  A lookup cannot be aborted and two login steps do not wait on the connection's socket, so those are waited for on a helper pool for
 *  what is left of the limit. Everything else is ended by closing the attempt's own sockets ([[ConnectSockets.expire]]), so the driver
 *  returns on the calling thread and nothing is released before the attempt has ended. */
private[connectors] final class SqlConnectDeadline private (val limit: FiniteDuration, val pools: SqlHelperPools, endsAt: Long) {

  def leftNanos: Long = endsAt - System.nanoTime()

  def passed: Boolean = leftNanos <= 0

  def exceeded: SqlConnectDeadlineException = new SqlConnectDeadlineException(limit)

  /** A deadline with `nanos` left, for the same attempt: time spent since `nanos` was read is not counted. */
  def resumed(nanos: Long): SqlConnectDeadline = new SqlConnectDeadline(limit, pools, System.nanoTime() + nanos)

  /** `resolve`, waited for until the deadline. Running out of time is thrown, never returned as a lookup failure. */
  def lookup(resolve: String => Try[Array[InetAddress]]): String => Try[Array[InetAddress]] =
    host => pools.lookup.within(leftNanos)(resolve(host)).getOrElse(throw exceeded)

  /** Runs `connect` with a timer that expires `sockets` at the deadline; the timer is removed when `connect` has ended. */
  def expiring[T](sockets: ConnectSockets)(connect: => T): T = {
    val timer = SqlConnectDeadline.timer.schedule((() => sockets.expire()): Runnable, leftNanos, TimeUnit.NANOSECONDS)
    try connect
    finally {
      timer.cancel(false)
      ()
    }
  }
}

private[connectors] object SqlConnectDeadline {

  /** Connection test, schema inference, source refresh and source preview. */
  val DefaultLimit: FiniteDuration = 15.seconds

  /** The pipeline engine's reads. */
  val EngineLimit: FiniteDuration = 30.seconds

  private lazy val timer: ScheduledThreadPoolExecutor = {
    val factory: ThreadFactory = task => {
      val t = new Thread(task, "sql-connect-deadline")
      t.setDaemon(true)
      t
    }
    val executor = new ScheduledThreadPoolExecutor(1, factory)
    executor.setRemoveOnCancelPolicy(true)
    executor
  }

  // Its own thread-local, not one of the egress guard's.
  private val running = new ThreadLocal[Option[SqlConnectDeadline]] {
    override def initialValue(): Option[SqlConnectDeadline] = None
  }

  def apply(limit: FiniteDuration, pools: SqlHelperPools = SqlHelperPools.default): SqlConnectDeadline =
    new SqlConnectDeadline(limit, pools, System.nanoTime() + limit.toNanos)

  /** The deadline of the attempt running on this thread, if any. */
  def current: Option[SqlConnectDeadline] = running.get()

  /** Runs `body` as part of `deadline`'s attempt on this thread. Set only around a driver connect and a pool's opener. */
  def run[T](deadline: SqlConnectDeadline)(body: => T): T = {
    val previous = running.get()
    running.set(Some(deadline))
    try body
    finally running.set(previous)
  }
}
