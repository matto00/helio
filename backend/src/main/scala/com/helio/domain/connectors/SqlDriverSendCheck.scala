package com.helio.domain.connectors

import org.postgresql.core.BaseConnection

import java.sql.Connection
import scala.util.Try

/** HEL-547: judges what the JDBC driver will actually send for the configured query, after connecting.
 *
 *  Two things differ from the text the guard lexed: (1) JDBC escape processing rewrites it (`conn.nativeSQL`, covered by
 *  [[ReadOnlySqlGuard.checkSentText]]), and (2) pgjdbc splits a prepared query at `;` with ITS OWN lexer and sends every
 *  fragment as its own statement in one batch. pgjdbc opens a dollar quote after a non-ASCII character
 *  (`Character.isJavaIdentifierPart`) where the server and the guard read one identifier, so it can split inside what the
 *  server reads as a `--` comment and run the second statement. The driver's own view of its split is the one authority:
 *  more than one statement is refused with the stacked-statement message. A trailing `;` or whitespace is dropped by
 *  pgjdbc and stays accepted. Connector/J never sets allowMultiQueries, so a mysql query is always one COM_QUERY. */
object SqlDriverSendCheck {

  val SplitUnknownMessage: String = "Query could not be checked: the driver's statement split could not be determined"

  def check(conn: Connection, query: String, dialect: String, reading: SessionModeReading): Either[String, Unit] =
    ReadOnlySqlGuard.checkSentText(query, dialect, reading, conn.nativeSQL).flatMap(_ => splitCheck(conn, query, dialect))

  private def splitCheck(conn: Connection, query: String, dialect: String): Either[String, Unit] =
    dialect match {
      case "postgresql" => pgSubqueryCount(conn, query).fold[Either[String, Unit]](Left(SplitUnknownMessage))(n => if (n > 1) Left(ReadOnlySqlGuard.StackedMessage) else Right(()))
      case _            => Right(())
    }

  /** The number of statements pgjdbc will send: the same String key and parse `prepareStatement` and `nativeSQL` use. */
  private[connectors] def pgSubqueryCount(conn: Connection, query: String): Option[Int] =
    Try {
      val cached = conn.unwrap(classOf[BaseConnection]).getQueryExecutor.createQuery(query, false, true)
      Option(cached.query.getSubqueries).fold(1)(_.length)
    }.toOption
}
