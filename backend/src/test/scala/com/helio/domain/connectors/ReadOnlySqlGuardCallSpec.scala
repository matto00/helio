package com.helio.domain.connectors

import com.helio.domain.connectors.SessionModeReading.{Known, Unreadable}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.lang.reflect.{InvocationHandler, InvocationTargetException, Method, Proxy}
import java.sql.{Connection, ResultSet, SQLException, Statement}
import java.util.concurrent.atomic.AtomicInteger

/** HEL-1943: the guard refuses `CALL` (and the JDBC call escape) for mysql and unknown dialects, because a mysql procedure
 *  with its own transaction control writes past the server read-only transaction. postgresql keeps `CALL`. */
class ReadOnlySqlGuardCallSpec extends AnyWordSpec with Matchers with ReadOnlySqlGuardSpecSupport {

  private val callMessage = keywordMessage("CALL")
  private val mysqlRead   = Known(MysqlSessionMode(noBackslashEscapes = false, ansiQuotes = false, mssql = false))

  private val refusedShapes = Seq(
    "CALL p()", "call p(1)", "/* x */ CALL p()", "( CALL p() )", "{call p()}", "{ CALL p() }", "{{call p()}}",
    "{? = call f()}", "{?=call f()}", "-- c\n CALL p()", "# c\n CALL p()", "CALL p();"
  )

  for (d <- Seq(Mysql, "oracle"); q <- refusedShapes) {
    s"[$d] check refuses: ${q.replace("\n", "\\n")}" in {
      ReadOnlySqlGuard.check(q, d) shouldBe Left(callMessage)
    }
    s"[$d] checkSentText refuses (identity rewrite): ${q.replace("\n", "\\n")}" in {
      ReadOnlySqlGuard.checkSentText(q, d, Unreadable, identity) shouldBe Left(callMessage)
    }
  }

  "ReadOnlySqlGuard.checkSentText" should {
    "[mysql] refuse a brace-free input that the driver rewrites to CALL p() (Connector/J nativeSQL of {call p()})" in {
      ReadOnlySqlGuard.checkSentText("SELECT 1", Mysql, mysqlRead, _ => "CALL p()") shouldBe Left(callMessage)
    }
    "[mysql] refuse the escape form even when the rewrite is the identity" in {
      ReadOnlySqlGuard.checkSentText("{call p()}", Mysql, mysqlRead, identity) shouldBe Left(callMessage)
    }
    "[mysql] still accept a plain SELECT through both checks" in {
      ReadOnlySqlGuard.checkSentText("SELECT 1", Mysql, mysqlRead, identity) shouldBe Right(())
    }
  }

  "ReadOnlySqlGuard CALL as a name" should {
    "[mysql] stay accepted as a backtick column and inside a literal" in {
      ReadOnlySqlGuard.check("SELECT `call` FROM t", Mysql) shouldBe Right(())
      ReadOnlySqlGuard.check("SELECT 'call p()' AS s", Mysql) shouldBe Right(())
    }
    "[mysql] stay accepted as a non-leading word" in {
      ReadOnlySqlGuard.check("SELECT call_count FROM t", Mysql) shouldBe Right(())
    }
    "[postgresql] still accept CALL p()" in {
      ReadOnlySqlGuard.check("CALL p()", Pg) shouldBe Right(())
      ReadOnlySqlGuard.check("call p(1)", Pg) shouldBe Right(())
    }
  }

  "ReadOnlySqlLexer" should {
    "lex {, ? and = as single Punct tokens in mysql (the escape matcher depends on it)" in {
      val tokens = ReadOnlySqlLexer.lex("{?=call f()}", postgres = false, ReadOnlySqlLexer.MysqlDefault).get
      tokens.take(4).map(t => (t.kind, t.text)) shouldBe
        Vector((TokenKind.Punct, "{"), (TokenKind.Punct, "?"), (TokenKind.Punct, "="), (TokenKind.Word, "call"))
    }
  }

  "SqlConnectionProbe" should {
    "[mysql] return the CALL message for CALL p() without opening a connection" in {
      val opened = new AtomicInteger(0)
      val r = SqlConnectionProbe.test("CALL p()", Mysql, () => { opened.incrementAndGet(); throw new IllegalStateException("must not connect") })
      r shouldBe Left(callMessage)
      opened.get shouldBe 0
    }
    "[mysql] return the CALL message for the escape form without opening a connection" in {
      val opened = new AtomicInteger(0)
      val r = SqlConnectionProbe.test("{call p()}", Mysql, () => { opened.incrementAndGet(); throw new IllegalStateException("must not connect") })
      r shouldBe Left(callMessage)
      opened.get shouldBe 0
    }
  }

  // --- probe mapping (design D5): a SqlQueryRefusedException from SqlReadOnlyTxn.begin keeps its specific message ---

  private def proxyOf[T](cls: Class[T])(f: (Method, Array[AnyRef]) => AnyRef): T =
    Proxy.newProxyInstance(getClass.getClassLoader, Array(cls), new InvocationHandler {
      override def invoke(p: Any, m: Method, a: Array[AnyRef]): AnyRef =
        try f(m, if (a == null) Array.empty[AnyRef] else a)
        catch { case e: InvocationTargetException => throw e.getCause }
    }).asInstanceOf[T]

  private def zero(rt: Class[_]): AnyRef =
    if (rt == java.lang.Boolean.TYPE) java.lang.Boolean.FALSE
    else if (rt == java.lang.Integer.TYPE) Integer.valueOf(0)
    else if (rt == java.lang.Long.TYPE) java.lang.Long.valueOf(0L)
    else null

  /** A mysql-ish connection: `SELECT @@SESSION.sql_mode` answers an empty mode, nativeSQL is the identity, and
   *  `SET SESSION TRANSACTION READ ONLY` fails, so `SqlReadOnlyTxn.begin` throws `SqlQueryRefusedException`. */
  private def readOnlyRefusingConnection(): Connection =
    proxyOf(classOf[Connection]) { (m, a) =>
      m.getName match {
        case "nativeSQL" => a(0)
        case "createStatement" =>
          proxyOf(classOf[Statement]) { (sm, sa) =>
            sm.getName match {
              case "executeQuery" =>
                proxyOf(classOf[ResultSet]) { (rm, _) =>
                  rm.getName match {
                    case "next"      => java.lang.Boolean.TRUE
                    case "getString" => ""
                    case _           => zero(rm.getReturnType)
                  }
                }
              case "execute" => throw new SQLException("raw driver text", "42000", 1064)
              case _         => zero(sm.getReturnType)
            }
          }
        case _ => zero(m.getReturnType)
      }
    }

  "SqlConnectionProbe.test mapping" should {
    "[mysql] return the specific read-only-not-enforced message, not the generic connection failure" in {
      val r = SqlConnectionProbe.test("SELECT 1", Mysql, () => readOnlyRefusingConnection())
      r shouldBe Left(ReadOnlySqlGuard.ReadOnlyNotEnforcedMessage)
      r should not be Left(SqlConnectionProbe.ConnectionFailedMessage)
    }
  }
}
