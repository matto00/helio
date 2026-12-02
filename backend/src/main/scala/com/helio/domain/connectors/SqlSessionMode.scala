package com.helio.domain.connectors

import org.postgresql.core.BaseConnection
import org.slf4j.LoggerFactory

import java.sql.Connection
import scala.util.Try

/** HEL-547 D2a: the lexing-relevant settings of a live session. */
sealed trait SqlSessionMode
final case class PgSessionMode(standardConformingStrings: Boolean) extends SqlSessionMode
final case class MysqlSessionMode(noBackslashEscapes: Boolean, ansiQuotes: Boolean, mssql: Boolean) extends SqlSessionMode

/** What reading a session produced: a known mode, nothing (guard tries every mode), or a mode flag the guard does not
 *  model (guard rejects). */
sealed trait SessionModeReading
object SessionModeReading {
  final case class Known(mode: SqlSessionMode)       extends SessionModeReading
  case object Unreadable                             extends SessionModeReading
  final case class Unmodelled(flags: Set[String])    extends SessionModeReading
}

object SqlSessionModeReader {

  private val log = LoggerFactory.getLogger(getClass)

  import SessionModeReading.{Known, Unmodelled, Unreadable}

  def read(conn: Connection, dialect: String): SessionModeReading =
    dialect match {
      case "postgresql" =>
        readPgViaUnwrap(conn).orElse(readPgViaShow(conn)).fold[SessionModeReading](Unreadable)(scs => Known(PgSessionMode(scs)))
      case "mysql" => readMysqlWith(() => queryMysqlSqlMode(conn))
      case _       => Unreadable
    }

  /** pgjdbc tracks the server's `standard_conforming_strings` ParameterStatus on the connection. */
  private[connectors] def readPgViaUnwrap(conn: Connection): Option[Boolean] =
    Try(conn.unwrap(classOf[BaseConnection]).getStandardConformingStrings).toOption

  private def readPgViaShow(conn: Connection): Option[Boolean] =
    Try {
      val st = conn.createStatement()
      try {
        val rs = st.executeQuery("SHOW standard_conforming_strings")
        rs.next() && ReadOnlySqlLexer.asciiUpper(rs.getString(1)) == "ON"
      } finally st.close()
    }.toOption

  private def queryMysqlSqlMode(conn: Connection): Option[String] =
    Try {
      val st = conn.createStatement()
      try {
        val rs = st.executeQuery("SELECT @@SESSION.sql_mode")
        if (rs.next()) Option(rs.getString(1)) else None
      } finally st.close()
    }.toOption.flatten

  /** The seam the mysql tests drive (no MySQL server in tests): `fetchSqlMode` returns `@@SESSION.sql_mode`. */
  private[connectors] def readMysqlWith(fetchSqlMode: () => Option[String]): SessionModeReading =
    Try(fetchSqlMode()).toOption.flatten match {
      case Some(mode) => parseMysqlSqlMode(mode)
      case None =>
        log.warn("could not read the mysql session sql_mode; the guard will check every mode")
        Unreadable
    }

  private val modelledFlags = Set("ANSI_QUOTES", "NO_BACKSLASH_ESCAPES", "MSSQL")

  /** sql_mode flags (MySQL 8 and MariaDB) that do not change how quotes, comments or identifiers lex. Anything outside
   *  this set and the modelled flags is unmodelled, and the guard fails closed on it. */
  private val lexingNeutralFlags = Set(
    "ALLOW_INVALID_DATES", "ANSI", "DB2", "EMPTY_STRING_IS_NULL", "ERROR_FOR_DIVISION_BY_ZERO", "HIGH_NOT_PRECEDENCE",
    "IGNORE_BAD_TABLE_OPTIONS", "IGNORE_SPACE", "MAXDB", "MYSQL323", "MYSQL40", "NO_AUTO_CREATE_USER",
    "NO_AUTO_VALUE_ON_ZERO", "NO_DIR_IN_CREATE", "NO_ENGINE_SUBSTITUTION", "NO_FIELD_OPTIONS", "NO_KEY_OPTIONS",
    "NO_TABLE_OPTIONS", "NO_UNSIGNED_SUBTRACTION", "NO_ZERO_DATE", "NO_ZERO_IN_DATE", "ONLY_FULL_GROUP_BY", "ORACLE",
    "PAD_CHAR_TO_FULL_LENGTH", "PIPES_AS_CONCAT", "POSTGRESQL", "REAL_AS_FLOAT", "SIMULTANEOUS_ASSIGNMENT",
    "STRICT_ALL_TABLES", "STRICT_TRANS_TABLES", "TIME_ROUND_FRACTIONAL", "TIME_TRUNCATE_FRACTIONAL", "TRADITIONAL"
  )

  /** Parses the comma list `@@SESSION.sql_mode` returns (implied flags are expanded by the server: MSSQL carries
   *  ANSI_QUOTES). MSSQL is also treated as implying ANSI_QUOTES, so the MSSQL token alone is never trusted. */
  def parseMysqlSqlMode(sqlMode: String): SessionModeReading = {
    val flags     = sqlMode.split(',').iterator.map(f => ReadOnlySqlLexer.asciiUpper(f.trim)).filter(_.nonEmpty).toSet
    val unmodelled = flags -- modelledFlags -- lexingNeutralFlags
    if (unmodelled.nonEmpty) {
      log.warn(s"mysql session sql_mode has flags the guard does not model: ${unmodelled.toSeq.sorted.mkString(",")}")
      Unmodelled(unmodelled)
    }
    else {
      val mssql = flags.contains("MSSQL")
      Known(MysqlSessionMode(
        noBackslashEscapes = flags.contains("NO_BACKSLASH_ESCAPES"),
        ansiQuotes = flags.contains("ANSI_QUOTES") || mssql,
        mssql = mssql
      ))
    }
  }
}
