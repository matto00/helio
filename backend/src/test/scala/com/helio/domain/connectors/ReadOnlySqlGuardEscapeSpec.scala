package com.helio.domain.connectors

import com.helio.domain.connectors.SessionModeReading.Known
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.TimeZone

/** HEL-547 final-gate round 4: the drivers rewrite JDBC escape syntax on prepare (`{fn ...}` is emitted verbatim by
 *  Connector/J, `{oj ...}` loses its braces in pgjdbc), so `{fn RENAME TABLE a TO b}` reaches the server as a bare
 *  RENAME. The guard must judge the rewritten text too. MySQL cannot run here: the rewrite is Connector/J 8.3.0's REAL
 *  `EscapeProcessor.escapeSQL` (a package-private class, called by reflection exactly as `ConnectionImpl.nativeSQL` does). */
class ReadOnlySqlGuardEscapeSpec extends AnyWordSpec with Matchers {

  private val Mysql = "mysql"

  /** `ConnectionImpl.nativeSQL(sql)` minus the live session: UTC, fractional seconds supported. */
  private def connectorJNativeSql(sql: String): String = {
    val cls     = Class.forName("com.mysql.cj.jdbc.EscapeProcessor")
    val method  = cls.getMethod("escapeSQL", classOf[String], classOf[TimeZone], classOf[Boolean], classOf[Boolean], Class.forName("com.mysql.cj.exceptions.ExceptionInterceptor"))
    method.setAccessible(true)
    val result = method.invoke(null, sql, TimeZone.getTimeZone("UTC"), java.lang.Boolean.TRUE, java.lang.Boolean.FALSE, null)
    result match {
      case s: String => s
      case other =>
        val f = other.getClass.getDeclaredField("escapedSql")
        f.setAccessible(true)
        f.get(other).asInstanceOf[String]
    }
  }

  private val defaultMode = Known(MysqlSessionMode(noBackslashEscapes = false, ansiQuotes = false, mssql = false))

  private def verdict(q: String) = ReadOnlySqlGuard.checkSentText(q, Mysql, defaultMode, connectorJNativeSql)

  "the Connector/J rewrite seam" should {
    "really strip the {fn ...} wrapper (so the cases below test a real rewrite)" in {
      connectorJNativeSql("{fn RENAME TABLE a TO b}") shouldBe "RENAME TABLE a TO b"
      connectorJNativeSql("SELECT {fn ucase(a)} FROM t") should include("ucase(a)")
    }
  }

  "ReadOnlySqlGuard.checkSentText on mysql" should {
    for ((q, kw) <- Seq(
        ("{fn RENAME TABLE a TO b}", "RENAME"), ("{fn GRANT SELECT ON db.t TO u}", "GRANT"),
        ("{fn SET GLOBAL general_log = 1}", "SET"), ("{fn KILL 5}", "KILL")
      ))
      s"[mysql] rejects the driver-rewritten $q" in {
        ReadOnlySqlGuard.check(q, Mysql) shouldBe Right(()) // the raw text is clean: that is the hole
        verdict(q) shouldBe Left(ReadOnlySqlGuard.keywordMessage(kw))
      }
    for (q <- Seq("SELECT {fn ucase(a)} FROM t", "SELECT 1 FROM t {oj LEFT OUTER JOIN u ON t.a = u.a}", "SELECT {d '2024-01-02'} AS d"))
      s"[mysql] keeps accepting the legitimate escape: $q" in { verdict(q) shouldBe Right(()) }
  }
}
