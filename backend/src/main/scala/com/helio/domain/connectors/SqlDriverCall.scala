package com.helio.domain.connectors

import org.slf4j.LoggerFactory

import java.sql.Connection
import scala.util.{Failure, Try}

/** HEL-2256: a driver error, held as an ordinary failure. Its message is fixed and value-free; the cause is for the server log only. */
final class SqlDriverErrorException(cause: LinkageError) extends RuntimeException("SQL driver error", cause)

/** HEL-2256: SQL driver calls go through here, so that driver errors become an ordinary connection failure. It converts a
 *  `LinkageError` and nothing else: `VirtualMachineError` (memory, stack), interrupts and control throwables pass through. */
private[connectors] object SqlDriverCall {

  private val log = LoggerFactory.getLogger(getClass)

  def apply[T](body: => T): T =
    try body
    catch { case e: LinkageError => throw new SqlDriverErrorException(e) }

  def attempt[T](body: => T): Try[T] = Try(apply(body))

  /** One cleanup step, which never stops the steps after it. True when it met a driver error, so the connection it ran on must
   *  not be reused. Any other failure of a cleanup step stays ignored. */
  def cleanup(body: => Unit): Boolean = attempt(body) match {
    case Failure(e: SqlDriverErrorException) =>
      log.error("SQL driver error while cleaning up", e)
      true
    case _ => false
  }

  /** Close `conn`, as a step (HEL-2264); after a driver error from `close` or a `close` that ran out of time, `abort` it, so its
   *  socket does not wait for garbage collection. */
  def close(conn: Connection): Unit =
    if (SqlOpenConnection.cleanup(conn)(conn.close())) { cleanup(conn.abort(_.run())); () }
}
