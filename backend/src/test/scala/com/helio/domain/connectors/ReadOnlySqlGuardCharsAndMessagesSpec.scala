package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.charset.StandardCharsets

/** ReadOnlySqlGuard character-set handling, executable comments, fail-closed input and message ordering
 *  (split out of ReadOnlySqlGuardSpec). */
class ReadOnlySqlGuardCharsAndMessagesSpec extends AnyWordSpec with Matchers with ReadOnlySqlGuardSpecSupport {

  "ReadOnlySqlGuard non-ASCII characters are identifier characters, never whitespace (final-gate CR1/CR2)" should {
    // MySQL/MariaDB apply my_isspace/my_iscntrl to the lead byte: after `--` only ASCII whitespace/control starts a comment.
    for (cp <- Seq("\u2003", "\u3000", "\u0085", "\u1680", "\u00A0")) {
      val label = f"U+${cp.codePointAt(0)}%04X"
      s"[mysql] rejects --$label hiding an INTO OUTFILE (mid-statement)" in {
        val q = s"SELECT 1 --$cp FROM (SELECT 0 AS `$cp`) t INTO OUTFILE '/x/o'"
        ReadOnlySqlGuard.check(q, Mysql) shouldBe Left(intoMessage)
      }
      s"[mysql] rejects --$label hiding an INTO OUTFILE (before FROM)" in {
        ReadOnlySqlGuard.check(s"SELECT 1 --$cp INTO OUTFILE '/x' FROM t", Mysql) shouldBe Left(intoMessage)
      }
      s"[mysql] still treats ASCII-whitespace -- as a comment after a $label char elsewhere" in {
        ReadOnlySqlGuard.check(s"SELECT 1 AS `$cp` -- INTO x", Mysql) shouldBe Right(())
      }
    }
    for (d <- Seq(Pg, Mysql))
      s"[$d] keeps accepting a non-ASCII character as part of an alias (old accepts AND new accepts)" in {
        val q = "SELECT (a)\u2003into FROM t"
        oldAccepts(q) shouldBe true
        ReadOnlySqlGuard.check(q, d) shouldBe Right(())
      }
    "[postgresql] a non-ASCII space after -- is still a comment (pg -- is unconditional)" in {
      ReadOnlySqlGuard.check("SELECT 1 --\u2003 INTO t", Pg) shouldBe Right(())
    }
  }

  "ReadOnlySqlGuard checks the text the driver sends (UTF-8 round trip; lone surrogates become ?)" should {
    // pgjdbc encodes the query with String.getBytes(UTF_8), which writes an unpaired surrogate as `?` (a pg operator char), so
    // the server can read E'..' or a dollar quote the guard would otherwise see as part of a word. Not rejected as such: normalised.
    val payloads = for (sur <- Seq("\uD800", "\uDC00"); body <- Seq("E'a\\' ' INTO t_e -- '", "$a$ ' $a$ INTO t_d -- '"))
      yield s"SELECT '{}'::jsonb $sur$body"
    for (q <- payloads) {
      val shown = q.map(c => if (c >= 0xD800 && c <= 0xDFFF) f"<U+${c.toInt}%04X>" else c.toString).mkString
      s"[postgresql] rejects (default mode): $shown" in { ReadOnlySqlGuard.check(q, Pg) shouldBe Left(intoMessage) }
      for (scs <- Seq(true, false))
        s"[postgresql] rejects (session scs=$scs): $shown" in {
          ReadOnlySqlGuard.checkInSession(q, Pg, SessionModeReading.Known(PgSessionMode(scs))) shouldBe Left(intoMessage)
        }
    }
    "[mysql] also checks the normalised text (a lone surrogate is ? on the wire there too)" in {
      // raw text reads `t<D800>` as a qualifier word; the wire text `t?.into` has no qualifier before the dot
      val q = "SELECT t\uD800.into FROM t"
      ReadOnlySqlGuard.check(q, Mysql) shouldBe Left(intoMessage)
      ReadOnlySqlGuard.check(q.replace('\uD800', '?'), Mysql) shouldBe Left(intoMessage)
    }
    for (d <- Seq(Pg, Mysql); q <- Seq("SELECT a FROM t", "SELECT 1 AS \uD83D\uDE00 FROM t", "SELECT '\uD83D\uDE00' AS e"))
      s"[$d] keeps accepting a surrogate-free or valid-pair query unchanged: $q" in {
        oldAccepts(q) shouldBe true
        new String(q.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8) shouldBe q
        ReadOnlySqlGuard.check(q, d) shouldBe Right(())
      }
  }

  "ReadOnlySqlGuard ASCII whitespace handling (pins on already-correct code)" should {
    for (d <- Seq(Pg, Mysql); (label, q, kw) <- Seq(
        ("tab", "\tGRANT ALL ON t TO u", "GRANT"), ("LF", "\nCOPY t TO '/tmp/x'", "COPY"), ("CRLF", "\r\nSET x = 1", "SET"),
        ("VT", "\u000BGRANT ALL ON t TO u", "GRANT"), ("FF", "\fGRANT ALL ON t TO u", "GRANT")
      ))
      s"[$d] rejects a leading $label before the keyword" in {
        ReadOnlySqlGuard.check(q, d) shouldBe Left(keywordMessage(kw))
      }
    for (d <- Seq(Pg, Mysql); q <- Seq("SELECT 1;\n", "SELECT\ta\r\nFROM t;\t", "SELECT t.\ninto FROM t", "SELECT\u000Ba\fFROM t"))
      s"[$d] keeps accepting ASCII whitespace (old accepts AND new accepts): ${q.replace("\n", "\\n").replace("\t", "\\t").replace("\r", "\\r")}" in {
        oldAccepts(q) shouldBe true
        ReadOnlySqlGuard.check(q, d) shouldBe Right(())
      }
  }

  "ReadOnlySqlGuard keywords match ASCII-only (final-gate round 2 CR1/CR2)" should {
    // Unicode case folding maps U+017F (long s) to S and U+0131 (dotless i) to I; both servers match keywords ASCII-only, so
    // `a<U+017F>` is an identifier, not AS, and cannot exempt the INTO that follows it.
    for (d <- Seq(Pg, Mysql, "oracle"); q <- Seq(
        "SELECT 1 a\u017F INTO OUTFILE '/x'", "SELECT 1 a\u017F INTO t", "SELECT x a\u017F INTO OUTFILE '/x' FROM (SELECT 42 AS x) t"
      ))
      s"[$d] rejects a non-ASCII look-alike of AS before INTO: $q" in {
        ReadOnlySqlGuard.check(q, d) shouldBe Left(intoMessage)
      }
    for (d <- Seq(Pg, Mysql); q <- Seq("SELECT x \u0131nto FROM t", "SELECT \u0131nto FROM t"))
      s"[$d] keeps accepting a dotless-i identifier (old accepts AND new accepts): $q" in {
        oldAccepts(q) shouldBe true
        ReadOnlySqlGuard.check(q, d) shouldBe Right(())
      }
    for (d <- Seq(Pg, Mysql); q <- Seq("SELECT \u00DF AS a FROM t", "\u017Fet x", "SELECT x \uFB01 FROM t"))
      s"[$d] never folds multi-character or look-alike expansions into keywords: $q" in {
        ReadOnlySqlGuard.check(q, d) shouldBe Right(())
      }
  }

  "ReadOnlySqlGuard mysql executable comments (OWNER-APPROVED back-compat DEVIATION, D2/D5)" should {
    val deviation = Seq("SELECT /*!40001 SQL_NO_CACHE */ * FROM t", "SELECT 1 /*!50000 AS x */", "SELECT '/*!'")
    rejectedWith(Mysql, execCommentMessage, deviation)
    // every /*! and /*M! evasion from the design rounds is refused up front
    rejectedWith(Mysql, execCommentMessage, Seq(
      "SELECT 1 /*!999999 AS */ INTO OUTFILE '/tmp/x'", "SELECT 2 /*M!999999 AS */ INTO OUTFILE '/tmp/x'",
      "SELECT 4 /*!999999 AS */ /*!50000 INTO OUTFILE '/tmp/x' */", "SELECT 6 /*!999999 t.*/ INTO OUTFILE '/tmp/x'",
      "SELECT 3 /*!999999 ' */ INTO OUTFILE '/tmp/x' -- '*/", "SELECT 1 /*M! AS */ INTO OUTFILE '/tmp/x'",
      "/*!999999 SELECT */ OPTIMIZE TABLE t", "SELECT /*!1. INTO OUTFILE '/tmp/x' */", "SELECT /*!1234e1into @v */",
      "SELECT 1 /*!100000into OUTFILE '/tmp/x' */", "SELECT 2 /*M!100000into OUTFILE '/tmp/x' */",
      "SELECT /*!500001. INTO OUTFILE '/tmp/x' */", "SELECT /*!500001e1into OUTFILE '/tmp/x' */",
      "/*!50000 OPTIMIZE TABLE t */"
    ))
    "an UNKNOWN dialect is refused the same way, after the old keyword check" in {
      ReadOnlySqlGuard.check("SELECT /*!40001 SQL_NO_CACHE */ * FROM t", "oracle") shouldBe Left(execCommentMessage)
      ReadOnlySqlGuard.check("SELECT /*!50000 DELETE */ 1", "oracle") shouldBe Left(oldMessage)
    }
    "[postgresql] a comment that starts with ! is an ordinary comment, even around an INTO-free query" in {
      ReadOnlySqlGuard.check("SELECT 1 /*! note */", Pg) shouldBe Right(())
      ReadOnlySqlGuard.check("SELECT '/*!' AS x", Pg) shouldBe Right(())
    }
    "[mysql] /*+ ... */ and ordinary comments stay accepted" in {
      ReadOnlySqlGuard.check("SELECT /*+ MAX_EXECUTION_TIME(1000) */ 1", Mysql) shouldBe Right(())
      ReadOnlySqlGuard.check("SELECT 1 /* ! not executable */", Mysql) shouldBe Right(())
    }
  }

  "ReadOnlySqlGuard unterminated input (D2 fail closed)" should {
    for (d <- Seq(Pg, Mysql)) {
      for (q <- Seq("SELECT 'abc", "SELECT \"abc", "SELECT 1 /* abc")) {
        s"[$d] rejects an unterminated token: $q" in { ReadOnlySqlGuard.check(q, d) shouldBe Left(unterminatedMessage) }
      }
    }
    "[mysql] rejects an unterminated backtick identifier" in {
      ReadOnlySqlGuard.check("SELECT `abc", Mysql) shouldBe Left(unterminatedMessage)
    }
    "[postgresql] rejects an unterminated dollar quote and unterminated nested comment" in {
      ReadOnlySqlGuard.check("SELECT $a$ abc", Pg) shouldBe Left(unterminatedMessage)
      ReadOnlySqlGuard.check("SELECT 1 /* /* */", Pg) shouldBe Left(unterminatedMessage)
    }
  }

  "ReadOnlySqlGuard messages and ordering (D5)" should {
    "never echo the query text in any rejection" in {
      val secret = "hunter2-pw-marker"
      val queries = Seq(
        s"SELECT '$secret'; SELECT 2", s"copy $secret", s"SELECT '$secret' INTO t", s"SELECT '$secret", s"SELECT '$secret' /*! x */"
      )
      for (d <- Seq(Pg, Mysql, "oracle"); q <- queries; msg <- ReadOnlySqlGuard.check(q, d).left.toOption)
        msg should not include secret
    }
    "an unknown dialect is checked under both dialects and rejected if either rejects" in {
      ReadOnlySqlGuard.check("SELECT 1", "oracle") shouldBe Right(())
      ReadOnlySqlGuard.check("SELECT 1; SELECT 2", "oracle") shouldBe Left(stackedMessage)
      // mysql lexing reads `# '` as a comment and sees the INTO; pg lexing reads a literal and does not
      val mysqlOnly = "SELECT 1 # '\n INTO t -- '"
      ReadOnlySqlGuard.check(mysqlOnly, Pg) shouldBe Right(())
      ReadOnlySqlGuard.check(mysqlOnly, Mysql) shouldBe Left(intoMessage)
      ReadOnlySqlGuard.check(mysqlOnly, "oracle") shouldBe Left(intoMessage)
      // and the other way round: a backslash-escaped quote is a literal end only under pg's standard strings
      val pgOnly = "SELECT 'a\\', 'b' INTO t -- '"
      ReadOnlySqlGuard.check(pgOnly, Pg) shouldBe Left(intoMessage)
      ReadOnlySqlGuard.check(pgOnly, Mysql) shouldBe Right(())
      ReadOnlySqlGuard.check(pgOnly, "oracle") shouldBe Left(intoMessage)
    }
    "message order: raw keyword check, then executable comment, then lexing, then stacked, leading keyword, INTO" in {
      ReadOnlySqlGuard.check("SELECT 'drop' /*! x */", Mysql) shouldBe Left(oldMessage)
      ReadOnlySqlGuard.check("grant x; SELECT 'a", Pg) shouldBe Left(unterminatedMessage)
      ReadOnlySqlGuard.check("grant x; SELECT 1 INTO t", Pg) shouldBe Left(stackedMessage)
      ReadOnlySqlGuard.check("grant x INTO t", Pg) shouldBe Left(keywordMessage("GRANT"))
    }
    "a CTE and basic selects are accepted in every dialect" in {
      for (d <- Seq(Pg, Mysql, "oracle")) {
        ReadOnlySqlGuard.check("WITH x AS (SELECT id FROM t) SELECT * FROM x", d) shouldBe Right(())
        ReadOnlySqlGuard.check("NOT VALID SQL AT ALL", d) shouldBe Right(())
        ReadOnlySqlGuard.check("", d) shouldBe Right(())
      }
    }
  }
}
