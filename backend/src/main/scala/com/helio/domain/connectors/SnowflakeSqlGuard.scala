package com.helio.domain.connectors

/** HEL-542 D5 layer 1: the Snowflake statement rules of [[ReadOnlySqlGuard]] (which first refuses the seven DDL and DML words anywhere in the
 *  text). Layer 2 is the server compiling the statement as a subquery before it runs (`SnowflakeStatements`). Messages are fixed strings, never
 *  the query. */
object SnowflakeSqlGuard {

  val ChainMessage: String          = "Query must be a single statement: '->>' is not permitted anywhere in the query, strings and comments included"
  val SystemFunctionMessage: String = "Query must be read-only: SYSTEM$ functions are not permitted anywhere in the query, strings and comments included"
  val StartMessage: String          = "Query must be read-only: it has to start with SELECT, WITH or an opening parenthesis"
  val ParenthesesMessage: String    = "Query could not be checked: its parentheses are not balanced"
  val CallMessage: String           = "Query must be read-only: CALL statements are not permitted"
  val ProcedureMessage: String      = "Query must be read-only: anonymous procedures (AS PROCEDURE) are not permitted"
  val IdentifierMessage: String     = "Query could not be checked: IDENTIFIER(...) is not permitted; write the name itself"
  val TableLiteralMessage: String   = "Query could not be checked: TABLE(...) over a string or a variable is not permitted; write the name itself"
  val StageMessage: String          = "Query may only read tables and views: staged files and file locations are not permitted"
  val UnsureMessage: String =
    "Query could not be checked: remove '//' comments, nested block comments, bare carriage returns in comments and any '$$' that follows a name"

  private val systemFunction = "(?i)SYSTEM\\$".r
  private val location       = "(?i)^\\s*(@|[a-z][a-z0-9+.\\-]*://)".r
  private val Starts         = Set("SELECT", "WITH")

  /** The statement to send: `query` as written, without its one trailing `;`. `Left` is the refusal. */
  def statement(query: String): Either[String, String] =
    if (query.contains("->>")) Left(ChainMessage)
    else if (systemFunction.findFirstIn(query).isDefined) Left(SystemFunctionMessage)
    else
      SnowflakeSqlLexer.lex(query) match {
        case Left(SnowflakeLexError.Unterminated) => Left(ReadOnlySqlGuard.UnterminatedMessage)
        case Left(SnowflakeLexError.Unsure)       => Left(UnsureMessage)
        case Right(tokens)                        => check(tokens).map(_.fold(query)(at => query.substring(0, at) + query.substring(at + 1)))
      }

  private def punct(t: SnowflakeToken, c: String): Boolean = t.kind == SnowflakeTokenKind.Punct && t.text == c
  private def word(t: SnowflakeToken, w: String): Boolean  = t.kind == SnowflakeTokenKind.Word && ReadOnlySqlLexer.asciiUpper(t.text) == w

  private def variable(t: SnowflakeToken): Boolean = (t.kind == SnowflakeTokenKind.Word && t.text.startsWith("$")) || punct(t, ":") || punct(t, "?")

  /** `Right` of the trailing `;`'s position, when there is one. */
  private def check(all: Vector[SnowflakeToken]): Either[String, Option[Int]] = {
    val semicolon = all.lastOption.filter(punct(_, ";"))
    val tokens    = if (semicolon.isDefined) all.init else all
    if (!tokens.headOption.exists(t => punct(t, "(") || Starts.exists(word(t, _)))) Left(StartMessage)
    else if (tokens.exists(punct(_, ";"))) Left(ReadOnlySqlGuard.StackedMessage)
    else if (!balanced(tokens)) Left(ParenthesesMessage)
    else tokens.indices.iterator.map(refusalAt(tokens, _)).collectFirst { case Some(r) => r }.toLeft(semicolon.map(_.start))
  }

  private def balanced(tokens: Vector[SnowflakeToken]): Boolean = {
    var depth = 0
    var i     = 0
    while (depth >= 0 && i < tokens.length) {
      if (punct(tokens(i), "(")) depth += 1 else if (punct(tokens(i), ")")) depth -= 1
      i += 1
    }
    depth == 0
  }

  private def refusalAt(tokens: Vector[SnowflakeToken], k: Int): Option[String] = {
    val t = tokens(k)
    def next(n: Int): Option[SnowflakeToken] = tokens.lift(k + n)
    def opens                                = next(1).exists(punct(_, "("))
    if (word(t, "CALL")) Some(CallMessage)
    else if (word(t, "AS") && next(1).exists(word(_, "PROCEDURE"))) Some(ProcedureMessage)
    else if (word(t, "INTO")) Some(ReadOnlySqlGuard.IntoMessage)
    else if (word(t, "IDENTIFIER") && opens) Some(IdentifierMessage)
    else if (word(t, "TABLE") && opens && next(2).exists(a => a.kind == SnowflakeTokenKind.Str || variable(a))) Some(TableLiteralMessage)
    else if (punct(t, "@")) Some(StageMessage)
    else if ((word(t, "FROM") || word(t, "JOIN")) && next(1).exists(a => a.kind == SnowflakeTokenKind.Str && location.findFirstIn(a.text).isDefined)) Some(StageMessage)
    else None
  }
}
