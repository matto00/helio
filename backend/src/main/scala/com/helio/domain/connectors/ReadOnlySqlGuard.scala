package com.helio.domain.connectors

import com.helio.domain.connectors.SessionModeReading.{Known, Unmodelled, Unreadable}

import java.nio.charset.StandardCharsets

/** HEL-547: the one shared, dialect-aware read-only guard every SQL-family connector routes a query through.
 *
 *  Order (D1): the previous keyword regex on the text the driver sends with its unchanged message, so every old rejection stays a
 *  rejection (including keywords inside literals); then, for mysql and any unknown dialect, the owner-approved refusal of
 *  executable comments (a slash-star followed by ! or M!); then a dialect-aware lex (comments removed, literal and quoted-identifier bodies
 *  blanked) and the statement checks on the masked tokens (HEL-1943: for mysql and unknown dialects these also refuse `CALL`
 *  and the JDBC call escape, which the read-only transaction does not stop). Messages are fixed strings: never user text, never an echo.
 *
 *  [[check]] lexes in the servers' default escape mode (create/infer/test/propose, before any connection);
 *  [[checkInSession]] re-runs in the session's actual mode after connecting (D2a). */
object ReadOnlySqlGuard {

  val DdlDmlMessage: String =
    "Query contains DDL/DML keywords (CREATE, DROP, ALTER, DELETE, INSERT, UPDATE, TRUNCATE) which are not permitted"
  val StackedMessage: String = "Query must be a single statement: statements separated by ';' are not permitted"
  val IntoMessage: String    = "Query must be read-only: SELECT ... INTO and other INTO clauses are not permitted"
  val UnterminatedMessage: String =
    "Query could not be checked: it contains an unterminated string, quoted identifier or comment"
  val ExecutableCommentMessage: String =
    "Query contains a MySQL executable comment (/*! or /*M!), which is not permitted: remove the comment"
  val UnmodelledModeMessage: String =
    "Query could not be checked: the database session uses an SQL mode the guard cannot analyse"
  val ReadOnlyViolationMessage: String = "Query must be read-only: the database refused a write in a read-only transaction"
  val ReadOnlyNotEnforcedMessage: String =
    "Query could not be run: the database session could not be placed in a read-only transaction"
  def keywordMessage(keyword: String): String = s"Query must be read-only: $keyword statements are not permitted"

  private val ddlDmlPattern     = """(?i)\b(CREATE|DROP|ALTER|DELETE|INSERT|UPDATE|TRUNCATE)\b""".r
  private val executableComment = """(?i)/\*M?!""".r

  private val PostgreSql = "postgresql"
  private val MySql      = "mysql"
  /** HEL-527: GoogleSQL, lexed with the mysql scanners (backtick identifiers, `#` comments, double-quoted strings). The mysql lexer is
   *  not GoogleSQL (e.g. `--` without a following space, triple-quoted and raw literals), so this is layer 1 only: the dry run's
   *  statement type is the authoritative check (see `BigQueryConnectorDriver`). */
  val BigQuery = "bigquery"
  /** HEL-542: Snowflake has its own lexer and rules ([[SnowflakeSqlGuard]]). */
  val Snowflake = "snowflake"

  /** First keywords that make a statement a write, privilege, session or administrative command (D4). Deliberately a
   *  leading-position denylist: several are unreserved and may be unquoted column names (`SELECT copy FROM t`). */
  private val leadingDenied: Set[String] = Set(
    "MERGE", "COPY", "GRANT", "REVOKE", "REASSIGN", "DO", "VACUUM", "CLUSTER", "REINDEX", "REFRESH", "COMMENT", "SECURITY",
    "IMPORT", "LOAD", "REPLACE", "RENAME", "LOCK", "UNLOCK", "FLUSH", "KILL", "SHUTDOWN", "INSTALL", "UNINSTALL",
    "CHECKPOINT", "PURGE", "ANALYZE", "OPTIMIZE", "REPAIR",
    "EXECUTE", "DEALLOCATE", "FETCH", "MOVE", "CLOSE", "HANDLER", "RELEASE",
    "SET", "RESET", "PREPARE", "BEGIN", "START", "COMMIT", "ROLLBACK", "SAVEPOINT", "DECLARE", "DISCARD", "LISTEN",
    "NOTIFY", "UNLISTEN", "USE", "SIGNAL", "RESIGNAL",
    // HEL-527: BigQuery's `EXPORT DATA` writes to Cloud Storage.
    "EXPORT"
  )

  def check(query: String, dialect: String): Either[String, Unit] =
    if (dialect == Snowflake) snowflakeStatement(query).map(_ => ())
    else run(query, dialect, scanners(dialect, None), lenientUnterminated = false)

  /** The Snowflake check (HEL-542), giving back the statement to send: the query without its one trailing `;`. */
  def snowflakeStatement(query: String): Either[String, String] = {
    val sent = wireText(query)
    oldKeywordCheck(sent).flatMap(_ => SnowflakeSqlGuard.statement(sent))
  }

  /** Re-check in the session's actual escape mode. `Unmodelled` rejects; `Unreadable` runs every mode (every combination
   *  of the modelled flags) and rejects when any mode that lexes cleanly rejects. */
  def checkInSession(query: String, dialect: String, reading: SessionModeReading): Either[String, Unit] =
    reading match {
      case Unmodelled(_) => oldKeywordCheck(wireText(query)).flatMap(_ => Left(UnmodelledModeMessage))
      case Known(mode)   => run(query, dialect, scanners(dialect, Some(mode)), lenientUnterminated = false)
      case Unreadable    => run(query, dialect, allModeScanners(dialect), lenientUnterminated = true)
    }

  /** Re-check in the session's mode the text as written AND the text the driver actually sends after JDBC escape
   *  processing (`rewrite` is the connection's `nativeSQL`: pgjdbc `Parser.replaceProcessing`, Connector/J
   *  `EscapeProcessor.escapeSQL`). Both drivers apply the same rewrite on `prepareStatement`, and it can drop the braces of
   *  `{oj ...}` or emit `{fn X}` as a bare statement, so the guard must judge the rewritten text too. */
  def checkSentText(query: String, dialect: String, reading: SessionModeReading, rewrite: String => String): Either[String, Unit] =
    checkInSession(query, dialect, reading).flatMap(_ => checkInSession(rewrite(query), dialect, reading))

  private[connectors] final case class Scanner(postgres: Boolean, mode: EscapeMode)

  private[connectors] def scanners(dialect: String, session: Option[SqlSessionMode]): Vector[Scanner] =
    (dialect, session) match {
      case (PostgreSql, Some(PgSessionMode(scs))) => Vector(Scanner(postgres = true, ReadOnlySqlLexer.pgMode(scs)))
      case (MySql, Some(MysqlSessionMode(nbe, ansi, mssql))) =>
        Vector(Scanner(postgres = false, ReadOnlySqlLexer.mysqlMode(nbe, ansi, mssql)))
      case (PostgreSql, _) => Vector(Scanner(postgres = true, ReadOnlySqlLexer.PgDefault))
      case (MySql, _)      => Vector(Scanner(postgres = false, ReadOnlySqlLexer.MysqlDefault))
      case (BigQuery, _)   => Vector(Scanner(postgres = false, ReadOnlySqlLexer.MysqlDefault))
      case _ => Vector(Scanner(postgres = true, ReadOnlySqlLexer.PgDefault), Scanner(postgres = false, ReadOnlySqlLexer.MysqlDefault))
    }

  /** Every combination of the modelled flags: pg both settings; mysql NO_BACKSLASH_ESCAPES x {none, ANSI_QUOTES,
   *  ANSI_QUOTES+MSSQL} (MSSQL implies ANSI_QUOTES). */
  private[connectors] def allModeScanners(dialect: String): Vector[Scanner] = {
    val pgAll = Vector(true, false).map(scs => Scanner(postgres = true, ReadOnlySqlLexer.pgMode(scs)))
    val mysqlAll = for {
      nbe          <- Vector(false, true)
      (ansi, mssql) <- Vector((false, false), (true, false), (true, true))
    } yield Scanner(postgres = false, ReadOnlySqlLexer.mysqlMode(nbe, ansi, mssql))
    dialect match {
      case PostgreSql => pgAll
      case MySql      => mysqlAll
      case BigQuery   => Vector(Scanner(postgres = false, ReadOnlySqlLexer.MysqlDefault))
      case _          => pgAll ++ mysqlAll
    }
  }

  /** The text the driver actually sends: the drivers encode the query as UTF-8, which writes an unpaired surrogate as `?`
   *  (a pg operator character that can open E'..' or a dollar quote the raw text hides). Every layer checks this text. A
   *  valid pair and surrogate-free text round-trip unchanged. Unpaired surrogates are normalised, not rejected. */
  private[connectors] def wireText(query: String): String =
    new String(query.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8)

  private def run(query: String, dialect: String, scans: Vector[Scanner], lenientUnterminated: Boolean): Either[String, Unit] = {
    val sent = wireText(query)
    oldKeywordCheck(sent)
      .flatMap(_ => executableCommentCheck(sent, dialect))
      .flatMap(_ => scanAll(sent, scans, lenientUnterminated, refuseCall = dialect != PostgreSql))
  }

  private def oldKeywordCheck(query: String): Either[String, Unit] =
    if (ddlDmlPattern.findFirstIn(query).isDefined) Left(DdlDmlMessage) else Right(())

  /** OWNER-APPROVED back-compat deviation: mysql (and an unknown dialect) refuses any raw slash-star-bang or slash-star-M-bang, even inside
   *  a literal. postgresql keeps it an ordinary comment. */
  private def executableCommentCheck(query: String, dialect: String): Either[String, Unit] =
    if (dialect != PostgreSql && executableComment.findFirstIn(query).isDefined) Left(ExecutableCommentMessage) else Right(())

  private def scanAll(query: String, scans: Vector[Scanner], lenientUnterminated: Boolean, refuseCall: Boolean): Either[String, Unit] = {
    val results = scans.map { s =>
      ReadOnlySqlLexer.lex(query, s.postgres, s.mode).toRight(UnterminatedMessage).flatMap(checkTokens(_, s.postgres, refuseCall))
    }
    val considered =
      if (lenientUnterminated && results.exists(_ != Left(UnterminatedMessage))) results.filter(_ != Left(UnterminatedMessage))
      else results
    considered.collectFirst { case l @ Left(_) => l }.getOrElse(Right(()))
  }

  // --- statement checks on the masked token stream ---

  private def isPunct(t: SqlToken, text: String): Boolean = t.kind == TokenKind.Punct && t.text == text
  private def isWord(t: SqlToken, word: String): Boolean =
    t.kind == TokenKind.Word && ReadOnlySqlLexer.asciiUpper(t.text) == word

  private def checkTokens(tokens: Vector[SqlToken], postgres: Boolean, refuseCall: Boolean): Either[String, Unit] = {
    val segments = tokens.foldLeft(Vector(false)) { (acc, t) =>
      if (isPunct(t, ";")) acc :+ false else acc.init :+ true
    }
    if (segments.count(identity) > 1) Left(StackedMessage)
    else {
      val statement = tokens.filterNot(isPunct(_, ";"))
      leadingKeywordCheck(statement, postgres)
        .flatMap(_ => if (refuseCall) callCheck(statement) else Right(()))
        .flatMap(_ => intoCheck(statement))
    }
  }

  private def leadingKeywordCheck(statement: Vector[SqlToken], postgres: Boolean): Either[String, Unit] =
    statement.dropWhile(isPunct(_, "(")) match {
      case first +: rest if first.kind == TokenKind.Word =>
        val keyword = ReadOnlySqlLexer.asciiUpper(first.text)
        if (!leadingDenied.contains(keyword)) Right(())
        else if (keyword == "ANALYZE" && !postgres && mysqlAnalyzeIsRead(rest)) Right(())
        else Left(keywordMessage(keyword))
      case _ => Right(())
    }

  /** HEL-1943 (owner-approved): for mysql and unknown dialects a statement whose first keyword is `CALL`, or the JDBC call
   *  escape `{call ...}` / `{? = call ...}`, is refused: a procedure with its own transaction control writes past the
   *  server read-only transaction. After dropping any leading run of `(` and `{`, the statement is refused when it starts
   *  with the word CALL (a), or with `? = CALL` (c). The `{` of (b) is covered by the run-dropping. */
  private def callCheck(statement: Vector[SqlToken]): Either[String, Unit] = {
    val head = statement.dropWhile(t => isPunct(t, "(") || isPunct(t, "{"))
    val isCall =
      head.headOption.exists(isWord(_, "CALL")) ||
        (head.lift(0).exists(isPunct(_, "?")) && head.lift(1).exists(isPunct(_, "=")) && head.lift(2).exists(isWord(_, "CALL")))
    if (isCall) Left(keywordMessage("CALL")) else Right(())
  }

  /** MariaDB `ANALYZE [FORMAT = <w>] [(] SELECT|WITH|VALUES` is a read (INTO and stacking still apply). */
  private def mysqlAnalyzeIsRead(rest: Vector[SqlToken]): Boolean = {
    val afterFormat =
      if (rest.headOption.exists(isWord(_, "FORMAT")) && rest.lift(1).exists(isPunct(_, "="))) rest.drop(3) else rest
    afterFormat.dropWhile(isPunct(_, "(")).headOption.exists(t => isWord(t, "SELECT") || isWord(t, "WITH") || isWord(t, "VALUES"))
  }

  private def intoCheck(statement: Vector[SqlToken]): Either[String, Unit] =
    if (statement.indices.exists(k => isWord(statement(k), "INTO") && !intoIsColumnLabel(statement, k))) Left(IntoMessage)
    else Right(())

  /** An `INTO` the grammar reads as a column label (the only positions a reserved word can be a name): (a) directly after
   *  the keyword `AS`; (b) after a qualifier `.`; (c) `XMLELEMENT|XMLPI ( NAME INTO`. */
  private def intoIsColumnLabel(s: Vector[SqlToken], k: Int): Boolean =
    (k >= 1 && isWord(s(k - 1), "AS") && asIntroducesLabel(s, k - 1)) ||
      (k >= 2 && isPunct(s(k - 1), ".") && isQualifier(s, k - 2)) ||
      (k >= 3 && isWord(s(k - 1), "NAME") && isPunct(s(k - 2), "(") && (isWord(s(k - 3), "XMLELEMENT") || isWord(s(k - 3), "XMLPI")))

  /** Whether the `AS` at `k` is the keyword that introduces a label, and not a name. Within the run of `AS` words that ends at
   *  `k`, the first is a name when a `.` (any dot) or the mysql `@@` stands before it and the keyword otherwise; the words
   *  after it alternate between the two. */
  private def asIntroducesLabel(s: Vector[SqlToken], k: Int): Boolean = {
    val beforeRun   = s.lastIndexWhere(t => !isWord(t, "AS"), k)
    val firstIsName = beforeRun >= 0 && (isPunct(s(beforeRun), ".") || isPunct(s(beforeRun), "@@"))
    ((k - beforeRun - 1) % 2 == 0) != firstIsName
  }

  /** What may stand before a qualifier dot: an unquoted word (keywords included) that does not directly abut a number,
   *  a quoted identifier, `)` or `]`; never a number, parameter, literal or a mysql user variable. */
  private[connectors] def isQualifier(s: Vector[SqlToken], k: Int): Boolean = {
    val t = s(k)
    t.kind match {
      case TokenKind.Word        => !(k >= 1 && s(k - 1).kind == TokenKind.Number && t.abutsPrevious)
      case TokenKind.QuotedIdent => true
      case TokenKind.Punct       => t.text == ")" || t.text == "]"
      case _                     => false
    }
  }
}
