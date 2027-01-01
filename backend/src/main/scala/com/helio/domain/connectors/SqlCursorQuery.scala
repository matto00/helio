package com.helio.domain.connectors

import com.helio.domain.connectors.SessionModeReading.{Known, Unmodelled, Unreadable}

/** HEL-2279 D5: the user's query, wrapped so that only rows from a cursor value on are read. `statement` is the query without its
 *  one trailing `;`; it stands on lines of its own, so a trailing comment cannot swallow the `)`. Every form still has to pass
 *  [[SqlDriverSendCheck]] on the live connection, as the query itself does. */
final class SqlCursorQuery private (val statement: String, dialect: String) {
  private val source = s"(\n$statement\n) helio_rows"

  /** The columns and their types, without a row. */
  def probe: String = s"SELECT * FROM $source WHERE 1 = 0"

  /** One row when the cursor column is empty anywhere. */
  def nulls(column: String): String = s"SELECT 1 FROM $source WHERE ${quoted(column)} IS NULL LIMIT 1"

  def newest(column: String, limit: Int): String = s"SELECT * FROM $source ORDER BY ${quoted(column)} DESC LIMIT $limit"

  /** Its one parameter is the value to read on from, that value included. */
  def from(column: String, limit: Int): String =
    s"SELECT * FROM $source WHERE ${quoted(column)} >= ? ORDER BY ${quoted(column)} ASC LIMIT $limit"

  private def quoted(column: String): String = {
    val quote = if (dialect == "mysql") "`" else "\""
    quote + column.replace(quote, quote + quote) + quote
  }
}

object SqlCursorQuery {

  /** `Left` is the refusal of a query that cannot be read in parts. `reading` is the live session's escape mode; without one the
   *  server's default is used, as [[ReadOnlySqlGuard.check]] does before connecting. With an unread mode every mode that can lex
   *  the text has to accept it and cut it in the same place. */
  def parse(query: String, dialect: String, reading: Option[SessionModeReading] = None): Either[String, SqlCursorQuery] = {
    val sent = ReadOnlySqlGuard.wireText(query)
    val scans = reading match {
      case None                => Right(ReadOnlySqlGuard.scanners(dialect, None))
      case Some(Known(mode))   => Right(ReadOnlySqlGuard.scanners(dialect, Some(mode)))
      case Some(Unreadable)    => Right(ReadOnlySqlGuard.allModeScanners(dialect))
      case Some(Unmodelled(_)) => Left(ReadOnlySqlGuard.UnmodelledModeMessage)
    }
    scans.flatMap { all =>
      val judged = all.flatMap(s => ReadOnlySqlLexer.lex(sent, s.postgres, s.mode).map(judge(sent, _, s.postgres)))
      judged.collectFirst { case Left(refusal) => refusal } match {
        case Some(refusal) => Left(refusal)
        case None =>
          judged.collect { case Right(statement) => statement }.distinct match {
            case Vector(statement) => Right(new SqlCursorQuery(statement, dialect))
            case _                 => Left(ReadOnlySqlGuard.UnterminatedMessage)
          }
      }
    }
  }

  /** Two result columns of one name: one of them would be lost unseen in a row object. Sorted, never hashed: the names are the
   *  user's database's. */
  def duplicateName(names: Seq[String]): Boolean = {
    val sorted = names.sorted
    sorted.indices.drop(1).exists(i => sorted(i) == sorted(i - 1))
  }

  private def isPunct(t: SqlToken, text: String): Boolean = t.kind == TokenKind.Punct && t.text == text
  private def isWord(t: SqlToken, words: Set[String]): Boolean =
    t.kind == TokenKind.Word && words.contains(ReadOnlySqlLexer.asciiUpper(t.text))

  private def judge(sent: String, tokens: Vector[SqlToken], postgres: Boolean): Either[String, String] = {
    val semicolon = tokens.lastOption.filter(isPunct(_, ";"))
    val body      = if (semicolon.isDefined) tokens.init else tokens
    // mysql has OFFSET only after LIMIT, and allows `offset` as a column name.
    val limiting = if (postgres) Set("LIMIT", "FETCH", "OFFSET") else Set("LIMIT", "FETCH")
    lazy val depths = body.scanLeft(0)((depth, t) => if (isPunct(t, "(")) depth + 1 else if (isPunct(t, ")")) depth - 1 else depth).tail
    if (body.exists(isPunct(_, ";"))) Left(ReadOnlySqlGuard.StackedMessage)
    else if (!body.headOption.exists(t => isPunct(t, "(") || isWord(t, Set("SELECT", "WITH")))) Left(SqlSyncMessages.NotPlainSelect)
    else if (depths.exists(_ < 0) || depths.last != 0) Left(SqlSyncMessages.Parentheses)
    else if (limited(body, depths, limiting)) Left(SqlSyncMessages.Limited)
    else Right(semicolon.fold(sent)(s => sent.substring(0, s.start) + sent.substring(s.start + 1)))
  }

  /** Whether a limiting word stands at the top level, parentheses around the whole statement not counted. */
  private def limited(body: Vector[SqlToken], depths: Vector[Int], limiting: Set[String]): Boolean = {
    // The pairs around the whole statement, in one pass: as many as it opens with and closes with, and no more than the
    // depth never falls below in between.
    val leading  = body.indexWhere(t => !isPunct(t, "("))
    val trailing = body.size - 1 - body.lastIndexWhere(t => !isPunct(t, ")"))
    val between  = depths.view.slice(leading, body.size - trailing).minOption
    val around   = (Vector(leading, trailing) ++ between).min
    // A word after a qualifier dot is a name (`t.offset`), by the guard's own rule for what a qualifier is (`1.LIMIT` is not).
    def named(i: Int): Boolean = i >= 2 && isPunct(body(i - 1), ".") && ReadOnlySqlGuard.isQualifier(body, i - 2)
    (around until body.size - around).exists(i => depths(i) == around && isWord(body(i), limiting) && !named(i))
  }
}
