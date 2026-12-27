package com.helio.domain.connectors

import scala.collection.mutable.ArrayBuffer

/** HEL-542 D5: a token of a Snowflake query. `text` of a `Str` or `Quoted` token is the body as written, without its delimiters. */
private[connectors] sealed trait SnowflakeTokenKind
private[connectors] object SnowflakeTokenKind {
  case object Word   extends SnowflakeTokenKind
  case object Str    extends SnowflakeTokenKind
  case object Quoted extends SnowflakeTokenKind
  case object Punct  extends SnowflakeTokenKind
}

private[connectors] final case class SnowflakeToken(kind: SnowflakeTokenKind, text: String, start: Int)

private[connectors] sealed trait SnowflakeLexError
private[connectors] object SnowflakeLexError {
  case object Unterminated extends SnowflakeLexError
  case object Unsure       extends SnowflakeLexError
}

/** Snowflake's own lexical rules: `'..'` with backslash escapes and doubled quotes, `"..."` identifiers, `$$..$$`, `--` and block comments.
 *  Whatever could be read two ways is an error, never a guess: `//` (a comment to Snowflake in scripting only), a block comment inside a block
 *  comment, a carriage return that is not part of a line break inside a `--` comment, and `$$` straight after an identifier character. Comments
 *  are dropped. */
private[connectors] object SnowflakeSqlLexer {

  import SnowflakeLexError._
  import SnowflakeTokenKind._

  private def wordChar(c: Char): Boolean = Character.isLetterOrDigit(c) || c == '_' || c == '$' || Character.isSurrogate(c)

  /** Anything a server might read as space: Unicode spaces, controls and zero-width format characters. */
  private def blank(c: Char): Boolean =
    Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isISOControl(c) || Character.getType(c) == Character.FORMAT

  def lex(sql: String): Either[SnowflakeLexError, Vector[SnowflakeToken]] = {
    val tokens = ArrayBuffer.empty[SnowflakeToken]
    val n      = sql.length
    var i      = 0
    var error: Option[SnowflakeLexError] = None

    def at(k: Int): Char = if (k < n) sql.charAt(k) else '\u0000'
    def starts(k: Int, s: String): Boolean = sql.startsWith(s, k)

    // The index of the closing quote of the literal or identifier opened at `from`, or -1.
    def closing(from: Int, quote: Char, escapes: Boolean): Int = {
      var k = from + 1
      var end = -1
      while (end < 0 && k < n) {
        if (escapes && sql.charAt(k) == '\\') k += 2
        else if (sql.charAt(k) != quote) k += 1
        else if (at(k + 1) == quote) k += 2
        else end = k
      }
      end
    }

    while (error.isEmpty && i < n) {
      val c = sql.charAt(i)
      if (starts(i, "--")) {
        var k = i + 2
        while (k < n && sql.charAt(k) != '\n' && error.isEmpty) {
          if (sql.charAt(k) == '\r' && at(k + 1) != '\n') error = Some(Unsure)
          k += 1
        }
        i = k
      } else if (starts(i, "//")) error = Some(Unsure)
      else if (starts(i, "/*")) {
        val end    = sql.indexOf("*/", i + 2)
        val nested = sql.indexOf("/*", i + 2)
        if (nested >= 0 && (end < 0 || nested < end)) error = Some(Unsure)
        else if (end < 0) error = Some(Unterminated)
        else i = end + 2
      } else if (starts(i, "$$")) {
        if (i > 0 && wordChar(sql.charAt(i - 1))) error = Some(Unsure)
        else {
          val end = sql.indexOf("$$", i + 2)
          if (end < 0) error = Some(Unterminated)
          else { tokens += SnowflakeToken(Str, sql.substring(i + 2, end), i); i = end + 2 }
        }
      } else if (c == '\'' || c == '"') {
        val end = closing(i, c, escapes = c == '\'')
        if (end < 0) error = Some(Unterminated)
        else { tokens += SnowflakeToken(if (c == '\'') Str else Quoted, sql.substring(i + 1, end), i); i = end + 1 }
      } else if (wordChar(c)) {
        var k = i + 1
        while (k < n && wordChar(sql.charAt(k)) && !starts(k, "$$")) k += 1
        tokens += SnowflakeToken(Word, sql.substring(i, k), i)
        i = k
      } else {
        if (!blank(c)) tokens += SnowflakeToken(Punct, c.toString, i)
        i += 1
      }
    }
    error.toLeft(tokens.toVector)
  }
}
