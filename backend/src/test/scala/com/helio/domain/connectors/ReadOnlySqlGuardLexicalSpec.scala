package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** ReadOnlySqlGuard lexical rules: numeric literals, postgresql string and identifier boundaries, mysql lexing
 *  (split out of ReadOnlySqlGuardSpec). */
class ReadOnlySqlGuardLexicalSpec extends AnyWordSpec with Matchers with ReadOnlySqlGuardSpecSupport {

  "ReadOnlySqlGuard numeric literal tokenisation (both dialects, D2)" should {
    evasion(Pg, Seq(
      "SELECT 1. INTO t", "SELECT a, 2. INTO t FROM y", "SELECT 1into t", "SELECT 1.5into t FROM y", "SELECT 1e1into t",
      "SELECT x, 2into t FROM y", "SELECT 1_0. INTO t", "SELECT a, 1_000. INTO t FROM y", "SELECT 1_0.5 AS a, 2_0. INTO t",
      "SELECT 1e+1into t", "SELECT 1e-1into t", "SELECT .5into t", "SELECT 1.e3into t",
      "SELECT 1 .into t", "SELECT 2e.into t", "SELECT 1.x.into t", "SELECT 1e'\\'' , 2 INTO t -- '",
      "SELECT 1_0into t", "SELECT 1$a$, 2 INTO t -- $a$"
    ))
    evasion(Mysql, Seq(
      "SELECT 1. INTO OUTFILE '/tmp/x'", "SELECT 1e+1into t", "SELECT 1e-1into t", "SELECT 1e1into OUTFILE '/tmp/x'",
      "SELECT 1e1into @v", "SELECT 1e+1into @v", "SELECT 1.5into t", "SELECT 1.5e1into t", "SELECT .5 INTO @v",
      "SELECT 1 .into t", "SELECT 1.x.into t"
    ))
    compat(Mysql, Seq(
      "SELECT 1into FROM t", "SELECT t2.1e1into FROM t2", "SELECT 0x1F FROM t", "SELECT 1einto FROM t"
    ))
    compat(Pg, Seq("SELECT 1 AS x, 1_000 AS y, 1.5 AS z, 1e5 AS w, .5 AS v FROM t", "SELECT 1_0.5 AS a FROM t"))
    "[postgresql] 1_0. is a number (pg 16+) so the following INTO is a SELECT INTO" in {
      ReadOnlySqlGuard.check("SELECT 1_0. INTO t", Pg) shouldBe Left(intoMessage)
    }
  }

  "ReadOnlySqlGuard postgresql string and identifier boundaries (D2)" should {
    evasion(Pg, Seq(
      "SELECT e'\\'' AS a, 1 AS b INTO t -- '",
      "SELECT E'\\'' AS a, 1 AS b INTO t -- '",
      "SELECT name'\\' AS a, 1 INTO t4 -- '",
      "SELECT 1 AS x$a$, 2 INTO t2 FROM y -- $a$",
      "SELECT $1, 2 INTO t FROM y"
    ))
    compat(Pg, Seq(
      "SELECT e'\\'' AS a, ' INTO t' AS b",
      "SELECT $$ ; into $$ AS x, $tag$ skip-free ; INTO $tag$ AS y",
      "SELECT 'it''s INTO' AS a",
      "SELECT \"a\"\"b\" FROM t",
      "SELECT $1 FROM t WHERE a = $2",
      "SELECT U&'d\\0061t' AS x"
    ))
    "[postgresql] an E prefix preceded by an identifier char does not open an escape string" in {
      // name'\' is the identifier `name` followed by the standard literal '\' -- the INTO is real code.
      ReadOnlySqlGuard.check("SELECT name'\\' AS a, 1 INTO t4 -- '", Pg) shouldBe Left(intoMessage)
    }
    "[postgresql] an uppercase and lowercase E prefix both open an escape string" in {
      ReadOnlySqlGuard.check("SELECT E'\\'' , 'x INTO y' AS a", Pg) shouldBe Right(())
      ReadOnlySqlGuard.check("SELECT e'\\'' , 'x INTO y' AS a", Pg) shouldBe Right(())
    }
    "[postgresql] an e directly after an identifier char is refused as unterminated, not read either way" in {
      ReadOnlySqlGuard.check("SELECT 1e'\\' , 2 INTO t -- '", Pg) shouldBe Left(unterminatedMessage)
    }
    "[postgresql] a dollar quote preceded by an identifier char does not open a quote" in {
      ReadOnlySqlGuard.check("SELECT 1 AS x$a$, 2 INTO t2 FROM y -- $a$", Pg) shouldBe Left(intoMessage)
    }
    "[postgresql] a dollar tag may not start with a digit ($1 is a parameter)" in {
      ReadOnlySqlGuard.check("SELECT $1$, 2 INTO t FROM y -- $1$", Pg).isLeft shouldBe true
    }
    "[postgresql] a standard literal does not take backslash escapes in the default mode" in {
      ReadOnlySqlGuard.check("SELECT 'a\\' AS a, 2 INTO t -- '", Pg) shouldBe Left(intoMessage)
    }
  }

  "ReadOnlySqlGuard mysql lexical rules (D2)" should {
    evasion(Mysql, Seq(
      "ANALYZE TABLE t", "ANALYZE LOCAL TABLE t", "ANALYZE NO_WRITE_TO_BINLOG TABLE t", "ANALYZE SELECT 1 INTO @v",
      "REASSIGN OWNED BY a TO b", "OPTIMIZE TABLE t", "REPAIR TABLE t"
    ))
    compat(Mysql, Seq(
      "ANALYZE SELECT * FROM t", "ANALYZE FORMAT=JSON SELECT a FROM t", "ANALYZE (SELECT 1)", "ANALYZE VALUES (1)",
      "ANALYZE WITH x AS (SELECT 1 AS a) SELECT a FROM x",
      "SELECT 'a\\' x INTO y' AS a FROM t", "SELECT `a``b` FROM t", "SELECT 'it''s' FROM t", "SELECT 1 # note INTO",
      "SELECT 1 -- note INTO", "SELECT 1 --x"
    ))
    "[mysql] --x (no whitespace after the dashes) is code, not a comment" in {
      ReadOnlySqlGuard.check("SELECT 1 --x INTO t", Mysql) shouldBe Left(intoMessage)
    }
    "[mysql] a double-quoted string takes backslash escapes by default (the INTO is inside the literal)" in {
      ReadOnlySqlGuard.check("SELECT \"a\\\" INTO t\" AS c", Mysql) shouldBe Right(())
    }
    "[mysql] a single-quoted string takes backslash escapes by default (the INTO is inside the literal)" in {
      ReadOnlySqlGuard.check("SELECT 'a\\' INTO t' AS c", Mysql) shouldBe Right(())
    }
    // user variables (task 3.3: the mysql user-variable token rule)
    evasion(Mysql, Seq(
      "SELECT @v. INTO OUTFILE '/tmp/x'", "SELECT a, @v. INTO OUTFILE '/tmp/x' FROM t", "SELECT 1, @a.b. INTO OUTFILE '/tmp/x'",
      "SELECT @v./* c */INTO OUTFILE '/tmp/x'", "SELECT @v.x. INTO OUTFILE '/tmp/x'",
      "SELECT 1 FROM t WHERE @v.$. INTO OUTFILE '/tmp/x'", "SELECT @vé. INTO OUTFILE '/tmp/x'"
    ))
    compat(Mysql, Seq("SELECT @a.b FROM t", "SELECT @@session.sql_mode", "SELECT @x := 1"))
    // optimizer hints are ordinary comments ending at the first */
    compat(Mysql, Seq(
      "SELECT /*+ don't */ 1", "SELECT /*+ it's a note */ a FROM t", "SELECT a /*+ owner's */ FROM t",
      "SELECT /*+ it's */ 'b */ INTO z' AS c FROM t /* ' */", "SELECT /*+ it's */ 'a */ ; b' AS c FROM t -- '"
    ))
  }
}
