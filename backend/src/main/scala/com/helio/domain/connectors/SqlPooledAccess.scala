package com.helio.domain.connectors

import com.helio.domain.model.SqlSource
import org.slf4j.LoggerFactory

import java.net.InetAddress
import java.sql.{Connection, SQLException}
import scala.concurrent.duration._
import scala.util.{Failure, Success, Try}

/** HEL-534 design D4: the borrow/return protocol for a SAVED postgresql source's pooled connection.
 *
 *  Borrow: config-shape and host egress re-check on EVERY borrow (refusal closes the source's pool and throws the same typed
 *  refusal an unpooled read gets), then an idle connection that passes the reset, else a new physical connection from the
 *  registry's `opener` (the `SqlConnectorDriver.connect` chokepoint, on this thread). The caller's `body` then runs the shared
 *  query body (send check, read-only transaction, query).
 *
 *  Return: the read-only transaction is rolled back and the same reset runs BEFORE the connection is kept idle, so an idle
 *  connection holds no lock or transaction on the customer's database. A connection is closed instead of kept when its reset
 *  fails, its pool is closed, its lifetime is over, the idle deque is full, or the read failed with a SQLSTATE class `08` or `57014`
 *  (connection trouble / a query cancel that could still land on a later read), or a driver error happened on it (HEL-2256).
 *
 *  The reset is `rollback` (only when autocommit is off: pgjdbc throws 25P01 otherwise), `setReadOnly(false)`,
 *  `setAutoCommit(true)`, `DISCARD ALL` (which also proves a borrowed connection alive). Session state it cannot clear (PRNG
 *  seed, dblink/postgres_fdw connections) stays inside one source, credential and owner (design D4a). */
private[connectors] object SqlPooledAccess {

  private val log = LoggerFactory.getLogger(getClass)

  def withConnection[T](
      source: SqlSource,
      resolveHost: String => Try[Array[InetAddress]],
      isBlocked: (String, InetAddress) => Boolean,
      registry: SqlPoolRegistry,
      limit: FiniteDuration = SqlConnectDeadline.DefaultLimit
  )(body: Connection => T): T = {
    val config = source.config
    SqlConnectorDriver.validateConfigShape(config).left.foreach { msg =>
      registry.discard(source.id, source.ownerId)
      throw SqlConfigRefusedException(msg)
    }
    // HEL-2256: one deadline for the host re-check and a new connection. A lookup that runs out of time is thrown, not returned, so the
    // source's pool is kept.
    val deadline = SqlConnectDeadline.current.getOrElse(SqlConnectDeadline(limit))
    SqlConnectorDriver.checkConfigEgress(config, deadline.lookup(resolveHost), isBlocked, failOnUnresolvable = true).left.foreach { msg =>
      registry.discard(source.id, source.ownerId)
      throw SqlEgressRefusedException(msg)
    }
    val pool = registry.poolFor(source.id, source.ownerId, SqlPoolRegistry.fingerprint(config))
    // HEL-2264: the reset of an idle connection counts in the same deadline, so lookup, reset and a new connection take `limit` in all.
    val pooled = pool.takeIdle().filter(p => readyToBorrow(p.conn, deadline))
      .getOrElse(PooledConnection(SqlConnectDeadline.run(deadline)(registry.opener(config, resolveHost, isBlocked)), registry.clock()))
    var failure: Option[Throwable] = None
    try body(pooled.conn)
    catch { case e: Throwable => failure = Some(e); throw e }
    finally giveBack(pool, pooled, failure)
  }

  /** The reset on borrow, with the close after a failed one, as one step of half the step limit (at most what `deadline` has left):
   *  an idle connection that stopped answering is replaced, not a failed read. */
  private def readyToBorrow(conn: Connection, deadline: SqlConnectDeadline): Boolean = {
    val atMost = (SqlOpenConnection.limit(conn) / 2) min (deadline.leftNanos max 0L).nanos
    SqlDriverCall.attempt(SqlOpenConnection.step(conn, Some(atMost))(reset(conn) || { SqlConnectionPool.closeQuietly(conn); false }))
      .getOrElse(false)
  }

  private def giveBack(pool: SqlConnectionPool, pooled: PooledConnection, failure: Option[Throwable]): Unit = {
    val kept = SqlDriverCall.attempt {
      failure.forall(!poisonsConnection(_)) && !pool.isClosed && !pool.lifetimeOver(pooled) &&
      SqlOpenConnection.step(pooled.conn)(SqlReadOnlyTxn.end(pooled.conn) && reset(pooled.conn)) &&
      // HEL-2346: asked after the closing step, whose answers may stay with the connection too. With too much kept it is closed, and
      // the next read opens a new one.
      !PgAnswerStatement.keepsTooMuch(pooled.conn) && pool.giveBack(pooled)
    }.getOrElse(false)
    if (!kept) SqlConnectionPool.closeQuietly(pooled.conn)
  }

  /** True when the session was restored to its connection-time state; false (the caller closes it) on any failure. */
  private[connectors] def reset(conn: Connection): Boolean =
    SqlDriverCall.attempt {
      if (!conn.getAutoCommit) conn.rollback()
      conn.setReadOnly(false)
      conn.setAutoCommit(true)
      val st          = conn.createStatement()
      var closeBroken = false
      try st.execute("DISCARD ALL")
      finally closeBroken = SqlDriverCall.cleanup(st.close())
      !closeBroken
    } match {
      case Success(clean) => clean
      case Failure(e: SqlDriverErrorException) =>
        log.error("SQL driver error in a pooled connection reset; closing it", e)
        false
      case Failure(e) =>
        log.warn(s"SQL pooled connection reset failed (SQLSTATE ${sqlState(e).getOrElse("none")}); closing it")
        false
    }

  private def sqlState(e: Throwable): Option[String] = e match {
    case s: SQLException => Option(s.getSQLState)
    case _               => None
  }

  /** SQLSTATE class 08 (connection exception) or 57014 (query canceled) anywhere in the cause/next chain. */
  private[connectors] def poisonsConnection(e: Throwable): Boolean = {
    def walk(t: Throwable, depth: Int): Boolean =
      depth < 20 && t != null && (t match {
        // HEL-1963: a limit refusal or a deadline aborted the connection (a streaming result was not drained): never reuse it.
        case _: SqlReadLimitException | _: SqlReadDeadlineException | _: SqlRowsBusyException => true
        // HEL-2264: a step ran out of time, so its socket is closed.
        case _: SqlStepLimitException => true
        // HEL-2256: a driver error. The raw form too: the pool sees it before the read's boundary converts it.
        case _: SqlDriverErrorException | _: LinkageError => true
        case s: SQLException =>
          Option(s.getSQLState).exists(st => st.startsWith("08") || st == "57014") || walk(s.getNextException, depth + 1) || walk(s.getCause, depth + 1)
        case other => walk(other.getCause, depth + 1)
      })
    walk(e, 0)
  }
}
