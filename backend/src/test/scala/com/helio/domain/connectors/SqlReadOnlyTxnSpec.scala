package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.lang.reflect.{InvocationHandler, InvocationTargetException, Method, Proxy}
import java.sql.{Connection, DatabaseMetaData, ResultSet, SQLException, Statement}
import scala.collection.mutable.ArrayBuffer

/** HEL-547 cycle 10: Connector/J 8.3.0 sends `set session transaction read only` on setReadOnly(true) only when it parses the
 *  server version as >= 5.6.5, and a MariaDB 10.x server announces itself as `5.5.5-10.x.y-MariaDB`, so on those servers the
 *  driver call alone leaves the session read-write. `SqlReadOnlyTxn` must therefore issue the statement itself on mysql and
 *  fail closed when the server-side flag is not on. MySQL cannot run in tests: this drives a Connection proxy that behaves
 *  like such a server (setReadOnly(true) is accepted and does nothing; the flag flips only on the explicit statement). */
class SqlReadOnlyTxnSpec extends AnyWordSpec with Matchers {

  private def def0(rt: Class[_]): AnyRef =
    if (rt == java.lang.Boolean.TYPE) java.lang.Boolean.FALSE
    else if (rt == java.lang.Integer.TYPE) Integer.valueOf(0)
    else if (rt == java.lang.Long.TYPE) java.lang.Long.valueOf(0L)
    else null

  private def proxyOf[T](cls: Class[T])(f: (Method, Array[AnyRef]) => AnyRef): T =
    Proxy.newProxyInstance(getClass.getClassLoader, Array(cls), new InvocationHandler {
      override def invoke(p: Any, m: Method, a: Array[AnyRef]): AnyRef =
        try f(m, if (a == null) Array.empty[AnyRef] else a)
        catch { case e: InvocationTargetException => throw e.getCause }
    }).asInstanceOf[T]

  /** A fake mysql-family connection. `varName` is the session variable the server exposes ("transaction_read_only", or the
   *  pre-11.1 MariaDB "tx_read_only"); `explicitStatementWorks` false = the SET errors; `flagFlips` false = the server
   *  accepts the SET but the flag stays 0. */
  private final class FakeMysql(
      version: String = "5.5.5-10.11.6-MariaDB", varName: String = "transaction_read_only",
      explicitStatementWorks: Boolean = true, flagFlips: Boolean = true) {
    val calls                = ArrayBuffer.empty[String]
    private var flag: String = "0"

    private def statement(): Statement = proxyOf(classOf[Statement]) { (m, a) =>
      m.getName match {
        case "execute" =>
          val sql = a(0).toString
          calls += s"execute:$sql"
          if (sql.equalsIgnoreCase("SET SESSION TRANSACTION READ ONLY")) {
            if (!explicitStatementWorks) throw new SQLException("raw driver text with secret-marker", "42000", 1064)
            if (flagFlips) flag = "1"
          }
          java.lang.Boolean.FALSE
        case "executeQuery" =>
          val sql = a(0).toString
          calls += s"query:$sql"
          if (!sql.contains(varName)) throw new SQLException(s"Unknown system variable", "HY000", 1193)
          resultSet(flag)
        case _ => def0(m.getReturnType)
      }
    }

    private def resultSet(v: String): ResultSet = proxyOf(classOf[ResultSet]) { (m, a) =>
      m.getName match {
        case "next"      => java.lang.Boolean.TRUE
        case "getString" => v
        case "getInt"    => Integer.valueOf(v.toInt)
        case _           => def0(m.getReturnType)
      }
    }

    val conn: Connection = proxyOf(classOf[Connection]) { (m, a) =>
      m.getName match {
        case "setAutoCommit" => calls += s"setAutoCommit:${a(0)}"; null
        case "setReadOnly"   => calls += s"setReadOnly:${a(0)}"; null // Connector/J's version gate: nothing is sent
        case "createStatement" => statement()
        case "rollback"      => calls += "rollback"; null
        case "getMetaData" =>
          proxyOf(classOf[DatabaseMetaData]) { (mm, _) => if (mm.getName == "getDatabaseProductVersion") version else def0(mm.getReturnType) }
        case _ => def0(m.getReturnType)
      }
    }
  }

  "SqlReadOnlyTxn.begin on mysql" should {
    "issue SET SESSION TRANSACTION READ ONLY itself, after autocommit off and setReadOnly(true), on a 5.5.5-10.x MariaDB" in {
      val s = new FakeMysql()
      SqlReadOnlyTxn.begin(s.conn, "mysql")
      s.calls.toList.take(3) shouldBe List("setAutoCommit:false", "setReadOnly:true", "execute:SET SESSION TRANSACTION READ ONLY")
    }
    "verify the server-side flag after the statement" in {
      val s = new FakeMysql()
      SqlReadOnlyTxn.begin(s.conn, "mysql")
      s.calls.exists(_.startsWith("query:SELECT @@SESSION.transaction_read_only")) shouldBe true
    }
    "fall back to tx_read_only on a MariaDB that predates transaction_read_only" in {
      val s = new FakeMysql(varName = "tx_read_only")
      SqlReadOnlyTxn.begin(s.conn, "mysql")
      s.calls.exists(_.contains("@@SESSION.tx_read_only")) shouldBe true
    }
    "fail closed with the curated message when the server flag is not on after the statement" in {
      val s = new FakeMysql(flagFlips = false)
      val e = the[SqlQueryRefusedException] thrownBy SqlReadOnlyTxn.begin(s.conn, "mysql")
      e.refusalMessage shouldBe ReadOnlySqlGuard.ReadOnlyNotEnforcedMessage
    }
    "fail closed with the curated message, never the driver text, when the statement errors" in {
      val s = new FakeMysql(explicitStatementWorks = false)
      val e = the[SqlQueryRefusedException] thrownBy SqlReadOnlyTxn.begin(s.conn, "mysql")
      e.refusalMessage shouldBe ReadOnlySqlGuard.ReadOnlyNotEnforcedMessage
      e.refusalMessage should not include "secret-marker"
    }
  }

  "SqlReadOnlyTxn.begin on postgresql" should {
    "rely on the driver's BEGIN READ ONLY and issue no statement of its own" in {
      val s = new FakeMysql()
      SqlReadOnlyTxn.begin(s.conn, "postgresql")
      s.calls.toList shouldBe List("setAutoCommit:false", "setReadOnly:true")
    }
  }

  "SqlReadOnlyTxn.end" should {
    "roll the transaction back" in {
      val s = new FakeMysql()
      SqlReadOnlyTxn.end(s.conn)
      s.calls.toList shouldBe List("rollback")
    }
    "never throw when the rollback fails" in {
      val c = proxyOf(classOf[Connection]) { (m, _) => if (m.getName == "rollback") throw new SQLException("boom") else def0(m.getReturnType) }
      noException should be thrownBy SqlReadOnlyTxn.end(c)
    }
  }

  "SqlDriverSendCheck.check on postgresql" should {
    "fail closed with the split-unknown message when pgjdbc's own split cannot be read" in {
      val c = proxyOf(classOf[Connection]) { (m, a) =>
        m.getName match {
          case "nativeSQL" => a(0)
          case "unwrap"    => throw new SQLException("not a pgjdbc connection")
          case _           => def0(m.getReturnType)
        }
      }
      SqlDriverSendCheck.check(c, "SELECT 1", "postgresql", SessionModeReading.Unreadable) shouldBe Left(SqlDriverSendCheck.SplitUnknownMessage)
    }
  }
}
