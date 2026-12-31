package com.helio.domain.connectors

import scala.collection.mutable.ArrayBuffer

/** How a session reads quotes. Defaults are the servers' defaults (see [[ReadOnlySqlLexer.PgDefault]],
 *  [[ReadOnlySqlLexer.MysqlDefault]]); [[ReadOnlySqlGuard.checkInSession]] lexes in the session's actual mode.
 *  `doubleQuoteIsIdentifier` makes a `"..."` a quoted identifier that takes `""` doubling and NO backslash escape
 *  (mysql ANSI_QUOTES, implied by MSSQL); `bracketIdentifiers` is MariaDB MSSQL mode (`[...]`, `]]` is a literal `]`). */
final case class EscapeMode(
    backslashInSingle: Boolean,
    backslashInDouble: Boolean,
    doubleQuoteIsIdentifier: Boolean,
    bracketIdentifiers: Boolean = false
)

private[connectors] sealed trait TokenKind
private[connectors] object TokenKind {
  case object Word        extends TokenKind
  case object Number      extends TokenKind
  case object Str         extends TokenKind
  case object QuotedIdent extends TokenKind
  case object UserVar     extends TokenKind
  case object Punct       extends TokenKind
}

/** One token of the masked stream. Literal and quoted-identifier bodies are gone (`text` is the delimiter), comments
 *  are gone; `abutsPrevious` is true when no whitespace or comment separates it from the token before it, `start` is where it
 *  begins in the lexed text. */
private[connectors] final case class SqlToken(kind: TokenKind, text: String, abutsPrevious: Boolean, start: Int)

/** HEL-547 D2: the hand-written, dialect-aware scanner behind [[ReadOnlySqlGuard]]. [[ReadOnlySqlLexer.lex]] returns
 *  None for an unterminated literal, quoted identifier or comment (fail closed). */
private[connectors] object ReadOnlySqlLexer {

  val PgDefault: EscapeMode    = EscapeMode(backslashInSingle = false, backslashInDouble = false, doubleQuoteIsIdentifier = true)
  val MysqlDefault: EscapeMode = EscapeMode(backslashInSingle = true, backslashInDouble = true, doubleQuoteIsIdentifier = false)

  def pgMode(standardConformingStrings: Boolean): EscapeMode = PgDefault.copy(backslashInSingle = !standardConformingStrings)

  def mysqlMode(noBackslashEscapes: Boolean, ansiQuotes: Boolean, mssql: Boolean): EscapeMode =
    EscapeMode(
      backslashInSingle = !noBackslashEscapes,
      backslashInDouble = !noBackslashEscapes,
      doubleQuoteIsIdentifier = ansiQuotes || mssql,
      bracketIdentifiers = mssql
    )

  def lex(query: String, postgres: Boolean, mode: EscapeMode): Option[Vector[SqlToken]] =
    new Scanner(query, postgres, mode).run()

  /** Both servers apply their space/control tests to the lead byte, so a non-ASCII character is an identifier character,
   *  never whitespace (U+2003, U+3000, U+0085 and U+1680 are not spaces to MySQL, MariaDB or pg). */
  private def isAsciiSpace(c: Char): Boolean          = c == ' ' || (c >= '\t' && c <= '\r')
  private def isAsciiSpaceOrControl(c: Char): Boolean = c < 32 || c == 127 || c == ' '

  /** ASCII-only upper-casing: both servers match keywords ASCII-only, while Unicode folding maps U+017F to S, U+0131 to I
   *  and expands U+00DF to SS, so `a<U+017F>` would be read as AS. A word with any character >= 128 never equals a keyword. */
  def asciiUpper(s: String): String = {
    val sb = new StringBuilder(s.length)
    s.foreach(c => sb.append(if (c >= 'a' && c <= 'z') (c - 32).toChar else c))
    sb.toString
  }

  private def isAsciiDigit(c: Char): Boolean  = c >= '0' && c <= '9'
  private def isAsciiLetter(c: Char): Boolean = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')

  /** `[A-Za-z0-9_$]` or non-ASCII: the characters an unquoted identifier continues with. */
  def isIdentChar(c: Char): Boolean = isAsciiLetter(c) || isAsciiDigit(c) || c == '_' || c == '$' || c >= 128

  private def isTagStart(c: Char): Boolean = isAsciiLetter(c) || c == '_' || c >= 128
  private def isTagCont(c: Char): Boolean  = isTagStart(c) || isAsciiDigit(c)

  private final class Scanner(q: String, pg: Boolean, m: EscapeMode) {
    private val n       = q.length
    private var i       = 0
    private var lastEnd = -1
    private val out     = ArrayBuffer.empty[SqlToken]

    def run(): Option[Vector[SqlToken]] = {
      var ok = true
      while (ok && i < n) ok = step()
      if (ok) Some(out.toVector) else None
    }

    private def emit(kind: TokenKind, text: String, start: Int, end: Int): Boolean = {
      out += SqlToken(kind, text, start == lastEnd, start)
      lastEnd = end
      i = end
      true
    }

    private def at(j: Int): Char = if (j < n) q.charAt(j) else '\u0000'

    private def step(): Boolean = {
      val c = q.charAt(i)
      if (isAsciiSpace(c)) { i += 1; true }
      else if (startsLineComment()) skipLineComment()
      else if (q.startsWith("/*", i)) skipBlockComment()
      else
        c match {
          case '\''                                   => quoted('\'', m.backslashInSingle, TokenKind.Str, i, i)
          case '"' if pg                              => quoted('"', backslash = false, TokenKind.QuotedIdent, i, i)
          case '"' if m.doubleQuoteIsIdentifier       => quoted('"', backslash = false, TokenKind.QuotedIdent, i, i)
          case '"'                                    => quoted('"', m.backslashInDouble, TokenKind.Str, i, i)
          case '`' if !pg                             => quoted('`', backslash = false, TokenKind.QuotedIdent, i, i)
          case '$' if pg                              => dollar()
          case '[' if !pg && m.bracketIdentifiers     => bracket()
          case '@' if !pg                             => userVariable()
          case '.'                                    => dot()
          case _ if isAsciiDigit(c)                   => number()
          case _ if isIdentChar(c)                    => word()
          case _                                      => emit(TokenKind.Punct, c.toString, i, i + 1)
        }
    }

    // --- comments (masked: they become whitespace and break abutment) ---

    private def startsLineComment(): Boolean =
      if (pg) q.startsWith("--", i)
      else q.charAt(i) == '#' || (q.startsWith("--", i) && (i + 2 >= n || isAsciiSpaceOrControl(q.charAt(i + 2))))

    private def skipLineComment(): Boolean = {
      var j = i
      while (j < n && q.charAt(j) != '\n' && !(pg && q.charAt(j) == '\r')) j += 1
      i = j
      true
    }

    private def skipBlockComment(): Boolean =
      if (pg) {
        var depth = 1
        var j     = i + 2
        while (j < n && depth > 0) {
          if (q.startsWith("/*", j)) { depth += 1; j += 2 }
          else if (q.startsWith("*/", j)) { depth -= 1; j += 2 }
          else j += 1
        }
        if (depth > 0) false else { i = j; true }
      } else {
        val end = q.indexOf("*/", i + 2)
        if (end < 0) false else { i = end + 2; true }
      }

    // --- quoted bodies ---

    /** Index just past the closing `quote` of a body that starts after `open`, or -1 when unterminated. `quote` doubled
     *  is a literal quote; a backslash skips the next character only when `backslash`. */
    private def closeIndex(open: Int, quote: Char, backslash: Boolean): Int = {
      var j      = open + 1
      var result = -1
      while (result < 0 && j < n) {
        val ch = q.charAt(j)
        if (backslash && ch == '\\') j += 2
        else if (ch == quote) { if (at(j + 1) == quote && j + 1 < n) j += 2 else result = j + 1 }
        else j += 1
      }
      result
    }

    private def quoted(quote: Char, backslash: Boolean, kind: TokenKind, tokenStart: Int, open: Int): Boolean = {
      val end = closeIndex(open, quote, backslash)
      if (end < 0) false else emit(kind, quote.toString, tokenStart, end)
    }

    private def bracket(): Boolean = {
      var j      = i + 1
      var result = -1
      while (result < 0 && j < n) {
        if (q.charAt(j) == ']') { if (at(j + 1) == ']' && j + 1 < n) j += 2 else result = j + 1 }
        else j += 1
      }
      if (result < 0) false else emit(TokenKind.QuotedIdent, "[", i, result)
    }

    /** pg `$tag$ ... $tag$`: opens only when the character before the first `$` is not an identifier character
     *  (`x$a$` is an identifier) and the tag is empty or starts with a letter/underscore (`$1` is a parameter). */
    private def dollar(): Boolean = {
      val precededByIdent = i > 0 && isIdentChar(q.charAt(i - 1))
      var j               = i + 1
      val opens =
        if (precededByIdent) false
        else if (at(j) == '$' && j < n) true
        else if (j < n && isTagStart(q.charAt(j))) {
          while (j < n && isTagCont(q.charAt(j))) j += 1
          j < n && q.charAt(j) == '$'
        } else false
      if (!opens) emit(TokenKind.Punct, "$", i, i + 1)
      else {
        val delimiter = q.substring(i, j + 1)
        val close     = q.indexOf(delimiter, j + 1)
        if (close < 0) false else emit(TokenKind.Str, "$", i, close + delimiter.length)
      }
    }

    // --- mysql user variables: ONE token of [A-Za-z0-9_.$] and non-ASCII, dots included ---

    private def userVariable(): Boolean = {
      val next = at(i + 1)
      if (i + 1 < n && next == '@') emit(TokenKind.Punct, "@@", i, i + 2)
      else if (i + 1 < n && (next == '\'' || next == '"' || next == '`')) emit(TokenKind.Punct, "@", i, i + 1)
      else {
        var j = i + 1
        while (j < n && (isIdentChar(q.charAt(j)) || q.charAt(j) == '.')) j += 1
        emit(TokenKind.UserVar, "@", i, j)
      }
    }

    // --- dot, numbers, words ---

    private def lastIsQualifiable: Boolean =
      out.lastOption.exists(t => t.kind == TokenKind.Word || t.kind == TokenKind.QuotedIdent)

    private def dot(): Boolean =
      if (!pg && lastEnd == i && lastIsQualifiable && i + 1 < n && isIdentChar(q.charAt(i + 1))) {
        // mysql: directly after `ident.` an identifier is read with no number logic (`t2.1e1into` is a column)
        emit(TokenKind.Punct, ".", i, i + 1)
        var j = i
        while (j < n && isIdentChar(q.charAt(j))) j += 1
        emit(TokenKind.Word, q.substring(i, j), i, j)
      } else if (i + 1 < n && isAsciiDigit(q.charAt(i + 1))) number()
      else emit(TokenKind.Punct, ".", i, i + 1)

    /** End of a digit run starting at `j`; pg digit groups are `digit(_?digit)*`. */
    private def digitsEnd(j: Int): Int = {
      var k    = j
      var more = true
      while (more && k < n) {
        val ch = q.charAt(k)
        if (isAsciiDigit(ch)) k += 1
        else if (pg && ch == '_' && k > j && isAsciiDigit(q.charAt(k - 1)) && k + 1 < n && isAsciiDigit(q.charAt(k + 1))) k += 1
        else more = false
      }
      k
    }

    /** End of an exponent (`e|E`, optional sign, digits) at `j`, or `j` when there is none. */
    private def exponentEnd(j: Int): Int =
      if (j < n && (q.charAt(j) == 'e' || q.charAt(j) == 'E')) {
        var k = j + 1
        if (k < n && (q.charAt(k) == '+' || q.charAt(k) == '-')) k += 1
        val e = digitsEnd(k)
        if (e > k) e else j
      } else j

    private def number(): Boolean = {
      val start = i
      var j     = digitsEnd(i)
      if (j < n && q.charAt(j) == '.') {
        j = exponentEnd(digitsEnd(j + 1))
        emit(TokenKind.Number, "0", start, j)
      } else if (pg) {
        emit(TokenKind.Number, "0", start, exponentEnd(j))
      } else {
        val e = exponentEnd(j)
        if (e > j) emit(TokenKind.Number, "0", start, e)
        else if (j < n && isIdentChar(q.charAt(j))) {
          // mysql: a digit-leading run followed by an identifier char is ONE identifier (`1into`, `0x1F`)
          while (j < n && isIdentChar(q.charAt(j))) j += 1
          emit(TokenKind.Word, q.substring(start, j), start, j)
        } else emit(TokenKind.Number, "0", start, j)
      }
    }

    private def word(): Boolean = {
      var j = i
      while (j < n && isIdentChar(q.charAt(j))) j += 1
      val text = q.substring(i, j)
      if (pg && (text == "e" || text == "E") && at(j) == '\'' && j < n) {
        // E'...' opens a backslash-escape string only when the character before it is not an identifier character. After
        // an identifier character (`1e'..'`) pg < 15 reads an escape string while pgjdbc and pg 15+ do not: ambiguous, so
        // refuse rather than guess.
        val end = if (i > 0 && isIdentChar(q.charAt(i - 1))) -1 else closeIndex(j, '\'', backslash = true)
        if (end < 0) false else emit(TokenKind.Str, "'", i, end)
      } else emit(TokenKind.Word, text, i, j)
    }
  }
}
