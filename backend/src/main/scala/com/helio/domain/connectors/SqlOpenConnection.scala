package com.helio.domain.connectors

import org.slf4j.LoggerFactory

import java.sql.Connection
import java.util.{Collections, WeakHashMap}
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{ExecutorService, Executors, TimeUnit}
import scala.concurrent.duration._
import scala.util.control.ControlThrowable

/** HEL-2264: a step on an open connection did not end within its limit. The text holds the limit only. */
final class SqlStepLimitException(val limit: FiniteDuration) extends RuntimeException(s"SQL step limit of $limit passed")

/** HEL-2264: the limits on a connection that is already open. A step is anything Helio runs on it other than the query and its
 *  fetches. No timeout is set on a socket or in a driver: a step that runs out of time has its connection's sockets closed, which
 *  makes the driver return on the calling thread, so nothing is released before the step has ended. */
private[connectors] object SqlOpenConnection {

  val DefaultLimit: FiniteDuration = 10.seconds

  private val log = LoggerFactory.getLogger(getClass)

  private val Running = 0
  private val Done    = 1
  private val Expired = 2

  // Neither driver's connection overrides `equals`, and a socket does not refer to its connection, so an entry goes with its connection.
  private val open = Collections.synchronizedMap(new WeakHashMap[Connection, ConnectSockets]())

  /** Daemon threads (created on demand, one per kill in flight), so that a kill that blocks cannot hold up a timer. */
  private val kills: ExecutorService = Executors.newCachedThreadPool { r =>
    val t = new Thread(r, "sql-connection-kill"); t.setDaemon(true); t
  }

  def register(conn: Connection, sockets: ConnectSockets): Unit = { open.put(conn, sockets); () }

  /** HEL-2346: the sockets of `conn`, if [[SqlConnectorDriver.connect]] opened it. */
  def sockets(conn: Connection): Option[ConnectSockets] = Option(open.get(conn))

  /** The step limit of `conn`; the default for a connection [[SqlConnectorDriver.connect]] did not open. */
  def limit(conn: Connection): FiniteDuration = Option(open.get(conn)).fold(DefaultLimit)(_.stepLimit)

  /** Ends `conn` without waiting for its server: the raw sockets first, because `abort` over TLS does not return while a write is
   *  blocked, then `abort`. The fallback is the driver's own `close`, not the step-limited one, so an expiry cannot loop. */
  def kill(conn: Connection): Unit = {
    Option(open.get(conn)).foreach(_.endOpen())
    if (SqlDriverCall.cleanup(conn.abort(_.run()))) { SqlDriverCall.cleanup(conn.close()); () }
  }

  def onKillThread(task: => Unit): Unit = kills.execute(() => task)

  /** Runs `body` on the calling thread and kills `conn` if it has not ended within the connection's step limit, or `atMost` if that
   *  is shorter. Whatever an expired body returned or threw becomes [[SqlStepLimitException]]. */
  def step[T](conn: Connection, atMost: Option[FiniteDuration] = None)(body: => T): T = {
    val own   = limit(conn)
    val bound = atMost.fold(own)(_ min own)
    val state = new AtomicInteger(Running)
    val timer = SqlConnectDeadline.after(bound.toNanos, TimeUnit.NANOSECONDS) {
      if (state.compareAndSet(Running, Expired)) onKillThread(kill(conn))
    }
    try {
      val outcome =
        try Right(body)
        catch {
          case e @ (_: VirtualMachineError | _: ControlThrowable) => throw e
          case e: Throwable                                       => Left(e)
        }
      if (!state.compareAndSet(Running, Done)) throw new SqlStepLimitException(bound)
      outcome.fold(e => throw e, identity)
    } finally {
      state.compareAndSet(Running, Done)
      timer.cancel(false)
      ()
    }
  }

  /** [[SqlDriverCall.cleanup]] as a step. True when the connection must not be reused: a driver error, or the step ran out of time. */
  def cleanup(conn: Connection, atMost: Option[FiniteDuration] = None)(body: => Unit): Boolean =
    try step(conn, atMost)(SqlDriverCall.cleanup(body))
    catch {
      case e: SqlStepLimitException =>
        log.warn(s"SQL cleanup step stopped at its limit (${e.limit}); the connection is closed")
        true
    }
}
