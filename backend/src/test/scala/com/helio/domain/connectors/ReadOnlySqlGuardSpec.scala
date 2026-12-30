package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec


/** HEL-547: the shared read-only guard. Compat corpus (old-regex oracle accepts AND the guard accepts, per dialect),
 *  evasion corpus (guard rejects), the owner-approved mysql executable-comment deviation list, the superset property
 *  and the rule-by-rule tests the mutation runs (tasks.md 3.3) target. Each case is one dialect-tagged test entry. */
class ReadOnlySqlGuardSpec extends AnyWordSpec with Matchers with ReadOnlySqlGuardSpecSupport {

  "ReadOnlySqlGuard superset of the old keyword check" should {
    val oldRejected = Seq(
      "CREATE TABLE foo (id INT)", "DROP TABLE foo", "ALTER TABLE foo ADD COLUMN bar TEXT", "DELETE FROM foo WHERE id = 1",
      "INSERT INTO foo VALUES (1)", "UPDATE foo SET bar = 1", "TRUNCATE TABLE foo", "create table foo (id int)",
      "drop table foo", "Delete From foo", "SELECT 'please delete me' AS note", "SELECT 1 /* drop */",
      "SELECT 1 -- delete", "SELECT \"update\" FROM t"
    )
    for (d <- Seq(Pg, Mysql, "oracle"); q <- oldRejected)
      s"[$d] still rejects with the identical old message: $q" in {
        ReadOnlySqlGuard.check(q, d) shouldBe Left(oldMessage)
      }

    "[mysql] rejects SELECT 1 /*!50000 DELETE */ with the OLD message (raw regex runs first)" in {
      ReadOnlySqlGuard.check("SELECT 1 /*!50000 DELETE */", Mysql) shouldBe Left(oldMessage)
    }

    val oldAccepted = Seq(
      "SELECT id, name FROM users", "SELECT updated_at FROM events", "SELECT deleted_flag FROM records",
      "SELECT inserted_by FROM logs", "SELECT truncate_id FROM archive_truncates"
    )
    for (d <- Seq(Pg, Mysql); q <- oldAccepted)
      s"[$d] keeps accepting word-boundary look-alikes: $q" in { ReadOnlySqlGuard.check(q, d) shouldBe Right(()) }
  }

  "ReadOnlySqlGuard stacked statements (D3)" should {
    for (d <- Seq(Pg, Mysql)) {
      s"[$d] rejects two statements" in { ReadOnlySqlGuard.check("SELECT 1; SELECT 2", d) shouldBe Left(stackedMessage) }
      s"[$d] rejects a comment-hidden stacked write" in {
        ReadOnlySqlGuard.check("SELECT 1 /* x */ ; grant all on t to public", d).isLeft shouldBe true
      }
      s"[$d] rejects SET ...; SELECT" in { ReadOnlySqlGuard.check("SET search_path = a; SELECT 1", d).isLeft shouldBe true }
      s"[$d] does not treat ; inside a literal, quoted identifier or comment as a separator" in {
        ReadOnlySqlGuard.check("SELECT ';' AS s /* ; */ FROM t;", d) shouldBe Right(())
        ReadOnlySqlGuard.check("SELECT 'a;b' AS s -- ; x", d) shouldBe Right(())
      }
      s"[$d] accepts a trailing ; and trailing blank statements" in {
        ReadOnlySqlGuard.check("SELECT 1;", d) shouldBe Right(())
        ReadOnlySqlGuard.check("SELECT 1; ; /* c */ ;", d) shouldBe Right(())
      }
    }
    "[postgresql] nested comments hide a ; the way the server reads them" in {
      ReadOnlySqlGuard.check("SELECT 1 /* /* */ ; SELECT 2 */", Pg) shouldBe Right(())
    }
    "[mysql] comments do not nest: the first */ ends the comment, exposing the stacked statement" in {
      ReadOnlySqlGuard.check("SELECT 1 /* /* */ ; SELECT 2 */", Mysql) shouldBe Left(stackedMessage)
    }
  }

  "ReadOnlySqlGuard leading keyword denylist (D4)" should {
    val leading = Seq(
      "MERGE", "COPY", "GRANT", "REVOKE", "REASSIGN", "DO", "VACUUM", "CLUSTER", "REINDEX", "REFRESH", "COMMENT",
      "SECURITY", "IMPORT", "LOAD", "REPLACE", "RENAME", "LOCK", "UNLOCK", "FLUSH", "KILL", "SHUTDOWN", "INSTALL",
      "UNINSTALL", "CHECKPOINT", "PURGE", "OPTIMIZE", "REPAIR", "EXECUTE", "DEALLOCATE", "FETCH", "MOVE", "CLOSE",
      "HANDLER", "RELEASE", "SET", "RESET", "PREPARE", "BEGIN", "START", "COMMIT", "ROLLBACK", "SAVEPOINT", "DECLARE",
      "DISCARD", "LISTEN", "NOTIFY", "UNLISTEN", "USE", "SIGNAL", "RESIGNAL"
    )
    for (d <- Seq(Pg, Mysql); k <- leading)
      s"[$d] rejects a leading $k with the curated message" in {
        ReadOnlySqlGuard.check(s"${k.toLowerCase} x y", d) shouldBe Left(keywordMessage(k))
      }
    for (d <- Seq(Pg, Mysql)) {
      s"[$d] rejects a leading keyword regardless of case and after a leading (" in {
        ReadOnlySqlGuard.check("CoPy (SELECT 1) TO '/tmp/x'", d) shouldBe Left(keywordMessage("COPY"))
        ReadOnlySqlGuard.check("((grant all on t to u))", d) shouldBe Left(keywordMessage("GRANT"))
      }
      s"[$d] accepts an unreserved new keyword used as a column or after the first word" in {
        ReadOnlySqlGuard.check("SELECT copy, merge, grant_id FROM t", d) shouldBe Right(())
      }
    }
    "[postgresql] rejects ANALYZE (no result set)" in {
      ReadOnlySqlGuard.check("ANALYZE t", Pg) shouldBe Left(keywordMessage("ANALYZE"))
      ReadOnlySqlGuard.check("ANALYZE SELECT 1", Pg) shouldBe Left(keywordMessage("ANALYZE"))
    }
    "[mysql] keeps CHECK TABLE and CHECKSUM TABLE accepted" in {
      for (q <- Seq("CHECK TABLE t", "CHECKSUM TABLE t")) ReadOnlySqlGuard.check(q, Mysql) shouldBe Right(())
    }
    "[mysql] refuses CALL (HEL-1943: a procedure with its own transaction control writes past the read-only txn)" in {
      ReadOnlySqlGuard.check("CALL p()", Mysql) shouldBe Left(keywordMessage("CALL"))
    }
    for (d <- Seq(Pg, Mysql))
      s"[$d] keeps SHOW, EXPLAIN, VALUES, TABLE and WITH accepted" in {
        for (q <- Seq("SHOW TABLES", "EXPLAIN SELECT 1", "VALUES (1), (2)", "TABLE t", "WITH x AS (SELECT id FROM t) SELECT * FROM x"))
          ReadOnlySqlGuard.check(q, d) shouldBe Right(())
      }
  }

  "ReadOnlySqlGuard INTO rule (D4) and its exemptions" should {
    for (d <- Seq(Pg, Mysql)) {
      s"[$d] rejects SELECT ... INTO with the curated message" in {
        ReadOnlySqlGuard.check("SELECT * INTO new_t FROM t", d) shouldBe Left(intoMessage)
        ReadOnlySqlGuard.check("SELECT name INTO t FROM a", d) shouldBe Left(intoMessage)
      }
    }
    for (d <- Seq(Mysql, "bigquery", "oracle"))
      rejectedWith(d, intoMessage, Seq(
        "SELECT 1 INTO OUTFILE '/tmp/x'", "SELECT t.as INTO OUTFILE '/tmp/x' FROM t", "SELECT 1 INTO DUMPFILE '/tmp/x'",
        "SELECT `t`.as INTO DUMPFILE '/tmp/x' FROM t", "SELECT p.t.as INTO @v FROM p.t", "SELECT a INTO @v FROM t",
        "SELECT t . as INTO @v FROM t", "SELECT 1 INTO @v", "SELECT t./* c */as INTO OUTFILE '/tmp/x' FROM t",
        "SELECT t.\nas\nINTO @v FROM t", "SELECT a, b INTO @a, @b FROM t", "SELECT 1 FROM .as INTO OUTFILE '/tmp/x'",
        "SELECT 1 FROM t , .as INTO @v", "SELECT 1 FROM t WHERE t.as INTO @v", "SELECT 1 AS as INTO @v",
        "SELECT 1 FROM t ORDER BY t.as -- c\nINTO @v", "SELECT @@as INTO @v"
      ))
    evasion(Pg, Seq("WITH a AS (SELECT 1) MERGE INTO t USING a ON true WHEN MATCHED THEN DO NOTHING"))
    rejectedWith(Pg, intoMessage, Seq(
      "SELECT 1 INTO t9", "SELECT 1 AS as INTO t9", "SELECT * INTO TEMP t9 FROM t", "SELECT t.as INTO t9 FROM t",
      "SELECT t.as AS as INTO t9 FROM t", "SELECT a, b INTO t9 FROM t", "SELECT \"t\".as INTO t9 FROM t",
      "SELECT p.t.as INTO t9 FROM p.t", "SELECT (t).as INTO t9 FROM t", "SELECT 1 INTO UNLOGGED TABLE t9",
      "SELECT t . as INTO t9 FROM t", "SELECT t./* c */as INTO t9 FROM t", "SELECT 1 AS /* c */ as\nINTO t9",
      "SELECT 1 as as as as INTO t9"
    ))
    // (a) AS
    compat(Pg, Seq(
      "SELECT t.as AS into FROM t", "SELECT 1 AS into", "SELECT t.as FROM t", "SELECT 1 AS as, 2 AS into",
      "SELECT t.into AS into, t.as AS into FROM t"
    ))
    compat(Mysql, Seq("SELECT t.as AS into FROM t", "SELECT 1 AS into, t.as FROM t"))
    // (b) qualifier dot
    compat(Pg, Seq(
      "SELECT (r).into FROM t", "SELECT t.into FROM t", "SELECT arr[1].into FROM a", "SELECT copy.into FROM t AS copy",
      "SELECT name.into FROM t AS name", "SELECT public.into.into FROM public.into", "SELECT t .into FROM t",
      "SELECT 1 /*! note */"
    ))
    compat(Mysql, Seq("SELECT t.into FROM t", "SELECT copy.into FROM t AS copy", "SELECT name.into FROM t AS name"))
    // (b) quoted-identifier qualifier
    compat(Pg, Seq("SELECT \"t\".into FROM (SELECT 1 AS into) AS \"t\""))
    compat(Mysql, Seq("SELECT `t`.into FROM t"))
    // (c) XMLELEMENT / XMLPI NAME
    compat(Pg, Seq("SELECT xmlelement(name into)", "SELECT xmlpi(name into)"))
    evasion(Pg, Seq("SELECT name INTO t9 FROM a", "SELECT xmlforest(name) INTO t FROM a", "SELECT foo(name into)"))
    "[postgresql] still rejects an INTO inside a literal-free query that merely follows an exempt one" in {
      ReadOnlySqlGuard.check("SELECT t.into INTO u FROM t", Pg) shouldBe Left(intoMessage)
      ReadOnlySqlGuard.check("SELECT 1 AS into INTO u", Pg) shouldBe Left(intoMessage)
    }
    "[postgresql] a keyword inside literals, identifiers and comments does not trigger the new checks" in {
      ReadOnlySqlGuard.check("SELECT \"copy\", 'grant into merge' AS s, t.into FROM t -- merge into", Pg) shouldBe Right(())
      ReadOnlySqlGuard.check("SELECT \"into\" FROM t", Pg) shouldBe Right(())
    }
    "[mysql] a keyword inside literals, backtick identifiers and comments does not trigger the new checks" in {
      ReadOnlySqlGuard.check("SELECT `copy`, 'grant into merge' AS s, t.into FROM t # merge into", Mysql) shouldBe Right(())
      ReadOnlySqlGuard.check("SELECT `into` FROM t -- into", Mysql) shouldBe Right(())
    }
  }
}
