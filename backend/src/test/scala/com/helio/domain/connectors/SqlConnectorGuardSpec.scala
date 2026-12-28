package com.helio.domain.connectors

import com.helio.domain.model.SqlSourceConfig
import com.helio.services.sources.ContentSourceSupport
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.SqlTestTls
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.lang.reflect.{InvocationHandler, InvocationTargetException, Method, Proxy}
import java.net.InetAddress
import java.sql.{Connection, DriverManager, SQLException}
import java.util.concurrent.atomic.AtomicInteger
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Success, Try}

/** HEL-547 tasks 3.4, 3.5, 3.7 (embedded-Postgres part): the connection probe, the run-time re-check in
 *  `SqlConnectorDriver.execute` (default mode before connecting, session mode after), and the pg session-mode reader. */
class SqlConnectorGuardSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private def await[T](f: Future[T]): T = Await.result(f, 20.seconds)

  private val stackedMessage = "Query must be a single statement: statements separated by ';' are not permitted"
  private val intoMessage    = "Query must be read-only: SELECT ... INTO and other INTO clauses are not permitted"
  private val oldMessage =
    "Query contains DDL/DML keywords (CREATE, DROP, ALTER, DELETE, INSERT, UPDATE, TRUNCATE) which are not permitted"

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  private var pg: EmbeddedPostgres = _

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    val admin = pg.getPostgresDatabase.getConnection
    try {
      val st = admin.createStatement()
      st.execute("CREATE DATABASE scs_off")
      st.execute("ALTER DATABASE scs_off SET standard_conforming_strings = off")
      st.execute("CREATE ROLE split_other")
      st.execute("CREATE TABLE split_victim (id int)")
      st.execute("CREATE ROLE ro_other")
      st.execute("CREATE TABLE ro_victim (id int)")
      st.execute("CREATE SEQUENCE seq_ro")
      st.close()
    } finally admin.close()
  }

  override def afterAll(): Unit = pg.close()

  private def cfg(query: String, database: String = "postgres", port: Int = -1, password: String = "postgres") =
    SqlTestTls.insecure(SqlSourceConfig("postgresql", "localhost", if (port < 0) pg.getPort else port, database, "postgres", password, query))

  /** A resolveHost seam that counts how often `connect` reached the egress check (one call per connection attempt). */
  private final class CountingResolver {
    val calls = new AtomicInteger(0)
    def apply(host: String): Try[Array[InetAddress]] = { calls.incrementAndGet(); Success(Array(InetAddress.getByName(host))) }
  }

  /** Wraps a real connection, recording every SQL text prepared/executed through it. */
  private def recording(open: () => Connection, seen: ArrayBuffer[String]): () => Connection = () => {
    val real = open()
    Proxy.newProxyInstance(getClass.getClassLoader, Array(classOf[Connection]), new InvocationHandler {
      override def invoke(proxy: Any, m: Method, args: Array[AnyRef]): AnyRef = {
        if ((m.getName == "prepareStatement" || m.getName == "prepareCall") && args != null) seen += args(0).toString
        try m.invoke(real, args: _*)
        catch { case e: InvocationTargetException => throw e.getCause }
      }
    }).asInstanceOf[Connection]
  }

  private def opener(config: SqlSourceConfig): () => Connection = () => SqlConnectorDriver.connect(config, isBlocked = admitLocalhost)

  private def tableExists(database: String, table: String): Boolean = {
    val conn = DriverManager.getConnection(pg.getJdbcUrl("postgres", database))
    try {
      val rs = conn.createStatement().executeQuery(s"SELECT to_regclass('public.$table') IS NOT NULL")
      rs.next(); rs.getBoolean(1)
    } finally conn.close()
  }

  "SqlConnectionProbe (task 3.4)" should {

    "return ok on a valid config and run SELECT 1, never the configured query" in {
      val seen = ArrayBuffer.empty[String]
      val r    = SqlConnectionProbe.test("NOT VALID SQL AT ALL", "postgresql", recording(opener(cfg("NOT VALID SQL AT ALL")), seen))
      r shouldBe Right(())
      seen.toList shouldBe List("SELECT 1")
    }

    "return the curated 'SQL connection failed' for a connection failure, with the password nowhere in the result" in {
      val password = "p4ss-HEL547-marker"
      val r = SqlConnectionProbe.test("SELECT 1", "postgresql", () =>
        throw new SQLException(s"FATAL: password authentication failed for user postgres (password=$password)"))
      r shouldBe Left("SQL connection failed")
      r.left.toOption.get should not include password
    }

    "never carry the password through SqlConnectorDriver.testConnection on an unreachable host either" in {
      val password = "p4ss-HEL547-marker"
      val r = await(SqlConnectorDriver.testConnection(cfg("SELECT 1", port = 1, password = password), ConnectorResolveContext.Internal, isBlocked = admitLocalhost))
      r shouldBe Left("SQL connection failed")
      r.left.toOption.get should not include password
    }

    "surface the guard's message and open NO connection for a guard-rejected query" in {
      val opened = new AtomicInteger(0)
      val r = SqlConnectionProbe.test("SELECT 1; SELECT 2", "postgresql", () => { opened.incrementAndGet(); opener(cfg("SELECT 1"))() })
      r shouldBe Left(stackedMessage)
      opened.get shouldBe 0
    }

    "keep the old keyword message for a keyword-bearing query" in {
      SqlConnectionProbe.test("DROP TABLE x", "postgresql", opener(cfg("SELECT 1"))) shouldBe Left(oldMessage)
    }

    "testConnection delegates: guard message first, no connection attempt (resolver never called)" in {
      val resolver = new CountingResolver
      val r = await(SqlConnectorDriver.testConnection(cfg("SELECT 1; SELECT 2"), ConnectorResolveContext.Internal, resolver.apply, admitLocalhost))
      r shouldBe Left(stackedMessage)
      resolver.calls.get shouldBe 0
    }

    "testConnection still returns ok for a reachable database with an unexecutable single-statement query" in {
      await(SqlConnectorDriver.testConnection(cfg("NOT VALID SQL AT ALL"), ConnectorResolveContext.Internal, isBlocked = admitLocalhost)) shouldBe Right(())
    }

    "testConnection keeps the egress refusal message verbatim" in {
      val r = await(SqlConnectorDriver.testConnection(cfg("SELECT 1").copy(host = "127.0.0.1"), ConnectorResolveContext.Internal))
      r.left.toOption.exists(_.startsWith("Egress refused")) shouldBe true
    }
  }

  "SqlConnectorDriver.execute re-check (task 3.5)" should {

    for (q <- Seq("SELECT 1; SELECT 2", "SET search_path = public; SELECT 1")) {
      s"return the guard message without connecting for the stored stacked query: $q" in {
        val resolver = new CountingResolver
        val r        = await(SqlConnectorDriver.execute(cfg(q), 10, resolver.apply, admitLocalhost))
        r shouldBe Left(stackedMessage)
        resolver.calls.get shouldBe 0
      }
    }

    "return the guard INTO message without connecting for a stored SELECT ... INTO" in {
      val resolver = new CountingResolver
      val r        = await(SqlConnectorDriver.execute(cfg("SELECT 1 AS a INTO should_not_exist"), 10, resolver.apply, admitLocalhost))
      r shouldBe Left(intoMessage)
      resolver.calls.get shouldBe 0
      tableExists("postgres", "should_not_exist") shouldBe false
    }

    "keep the old keyword message for a stored keyword query" in {
      await(SqlConnectorDriver.execute(cfg("SELECT 'delete'"), 10, isBlocked = admitLocalhost)) shouldBe Left(oldMessage)
    }

    "still run a clean single statement (control, connects exactly once)" in {
      val resolver = new CountingResolver
      val r        = await(SqlConnectorDriver.execute(cfg("SELECT 1 AS one;"), 10, resolver.apply, admitLocalhost))
      r.isRight shouldBe true
      resolver.calls.get shouldBe 1
    }

    "reach fetch and inferSchema through the same re-check" in {
      await(SqlConnectorDriver.fetch(cfg("SELECT 1; SELECT 2"), 10, ConnectorResolveContext.Internal, isBlocked = admitLocalhost)) shouldBe Left(stackedMessage)
      await(SqlConnectorDriver.inferSchema(cfg("SELECT 1; SELECT 2"), ConnectorResolveContext.Internal, isBlocked = admitLocalhost)) shouldBe Left(stackedMessage)
    }
  }

  "session-mode re-check on embedded Postgres with standard_conforming_strings=off (task 3.7)" should {
    val evasion = "SELECT 'a\\', ' INTO t5 -- '"

    "have a query that is clean in the default mode (so only the session-mode pass can reject it)" in {
      ReadOnlySqlGuard.check(evasion, "postgresql") shouldBe Right(())
    }

    "read the session setting through BaseConnection (the unwrap path)" in {
      val off = SqlConnectorDriver.connect(cfg("SELECT 1", database = "scs_off"), isBlocked = admitLocalhost)
      val on  = SqlConnectorDriver.connect(cfg("SELECT 1"), isBlocked = admitLocalhost)
      try {
        SqlSessionModeReader.readPgViaUnwrap(off) shouldBe Some(false)
        SqlSessionModeReader.readPgViaUnwrap(on) shouldBe Some(true)
        SqlSessionModeReader.read(off, "postgresql") shouldBe SessionModeReading.Known(PgSessionMode(false))
        SqlSessionModeReader.read(on, "postgresql") shouldBe SessionModeReading.Known(PgSessionMode(true))
      } finally { off.close(); on.close() }
    }

    "make execute reject the query after connecting, before preparing it, and create no table" in {
      val resolver = new CountingResolver
      val r        = await(SqlConnectorDriver.execute(cfg(evasion, database = "scs_off"), 10, resolver.apply, admitLocalhost))
      r shouldBe Left(intoMessage)
      resolver.calls.get shouldBe 1 // it DID connect: this is the session-mode pass
      tableExists("scs_off", "t5") shouldBe false
    }

    "make the probe reject it after connecting, with no statement prepared" in {
      val seen = ArrayBuffer.empty[String]
      val r    = SqlConnectionProbe.test(evasion, "postgresql", recording(opener(cfg(evasion, database = "scs_off")), seen))
      r shouldBe Left(intoMessage)
      seen shouldBe empty
    }

    "run the same query in a database in the default mode (control: the rejection is the session-mode one)" in {
      val r = await(SqlConnectorDriver.execute(cfg(evasion), 10, isBlocked = admitLocalhost))
      r.isRight shouldBe true
    }
  }

  "driver-side JDBC escape rewrite on embedded Postgres (final-gate round 4)" should {
    // pgjdbc's Parser.replaceProcessing drops the braces of {oj ...}, so the server receives a bare DO/GRANT/SET/COPY.
    val rewritten = Seq(
      "{oj DO $$BEGIN PERFORM 1; END$$}" -> "DO", "{oj GRANT SELECT ON pg_class TO PUBLIC}" -> "GRANT",
      "{oj SET search_path TO public}" -> "SET", "{oj COPY (SELECT 1) TO '/dev/null'}" -> "COPY"
    )
    for ((q, kw) <- rewritten) {
      s"make execute return the guard message for $q" in {
        ReadOnlySqlGuard.check(q, "postgresql") shouldBe Right(()) // the raw text is clean: that is the hole
        await(SqlConnectorDriver.execute(cfg(q), 10, isBlocked = admitLocalhost)) shouldBe Left(ReadOnlySqlGuard.keywordMessage(kw))
      }
      s"make the probe refuse $q with no statement prepared" in {
        val seen = ArrayBuffer.empty[String]
        SqlConnectionProbe.test(q, "postgresql", recording(opener(cfg(q)), seen)) shouldBe Left(ReadOnlySqlGuard.keywordMessage(kw))
        seen shouldBe empty
      }
    }
    "fail (nothing is sent) when pgjdbc itself cannot rewrite a } inside a literal in {oj ...}" in {
      // pgjdbc's escape body is quote-tracked: a } inside a literal is an unterminated-literal error, not a rewrite
      val q = "{oj GRANT SELECT ON pg_class TO PUBLIC '}'"
      await(SqlConnectorDriver.execute(cfg(q), 10, isBlocked = admitLocalhost)) shouldBe Left("SQL execution failed")
    }
    "keep executing SELECT {fn ucase('a')} AS u" in {
      await(SqlConnectorDriver.execute(cfg("SELECT {fn ucase('a')} AS u"), 10, isBlocked = admitLocalhost)).isRight shouldBe true
    }
    "keep executing an {oj ...} outer join" in {
      val q = "SELECT a.id FROM {oj (SELECT 1 AS id) a LEFT OUTER JOIN (SELECT 1 AS id) b ON a.id = b.id}"
      await(SqlConnectorDriver.execute(cfg(q), 10, isBlocked = admitLocalhost)).isRight shouldBe true
    }
  }

  "pgjdbc's own statement split (final-gate round 5)" should {
    // pgjdbc opens a dollar quote after a non-ASCII char (isJavaIdentifierPart), the server and the guard do not; pgjdbc
    // then splits at a ; the server reads inside a -- comment, and runs the second statement.
    val nbsp = "\u00A0"
    val times = "\u00D7"
    val splitPayloads = Seq(
      s"SELECT 1 AS x$nbsp$$a$$ -- $$a$$ ; GRANT ALL ON TABLE split_victim TO split_other",
      s"SELECT 1 AS x$times$$a$$ -- $$a$$ ; DO $$b$$BEGIN EXECUTE 'CRE' || 'ATE TABLE split_pwned (x int)'; END$$b$$"
    )
    def sideEffects(): (Boolean, Boolean) = {
      val conn = DriverManager.getConnection(pg.getJdbcUrl("postgres", "postgres"))
      try {
        val rs = conn.createStatement().executeQuery(
          "SELECT has_table_privilege('split_other', 'split_victim', 'SELECT'), to_regclass('public.split_pwned') IS NOT NULL")
        rs.next(); (rs.getBoolean(1), rs.getBoolean(2))
      } finally conn.close()
    }
    for (q <- splitPayloads) {
      val shown = q.replace(nbsp, "<NBSP>").replace(times, "<TIMES>")
      s"make execute return the stacked-statement message and run nothing: $shown" in {
        ReadOnlySqlGuard.check(q, "postgresql") shouldBe Right(()) // the guard's lexer sees one SELECT: that is the hole
        await(SqlConnectorDriver.execute(cfg(q), 10, isBlocked = admitLocalhost)) shouldBe Left(stackedMessage)
        sideEffects() shouldBe ((false, false))
      }
      s"make the probe refuse it with no statement prepared: $shown" in {
        val seen = ArrayBuffer.empty[String]
        SqlConnectionProbe.test(q, "postgresql", recording(opener(cfg(q)), seen)) shouldBe Left(stackedMessage)
        seen shouldBe empty
      }
    }
    "run the ASCII control as one SELECT: x$a$ is one identifier and the rest is a -- comment (pgjdbc agrees, no split)" in {
      val q = "SELECT 1 AS x$a$ -- $a$ ; GRANT ALL ON TABLE split_victim TO split_other"
      val r = await(SqlConnectorDriver.execute(cfg(q), 10, isBlocked = admitLocalhost))
      r.isRight shouldBe true
      sideEffects() shouldBe ((false, false))
    }
    "keep accepting a trailing ; and whitespace" in {
      for (q <- Seq("SELECT 1 AS one;", "SELECT 1 AS one ;  \n", "SELECT 1 AS one; ; "))
        await(SqlConnectorDriver.execute(cfg(q), 10, isBlocked = admitLocalhost)).isRight shouldBe true
    }
  }

  "the server-enforced read-only transaction (final-gate round 5, layer 2)" should {
    def roState(): (Boolean, Set[String], Boolean) = {
      val conn = DriverManager.getConnection(pg.getJdbcUrl("postgres", "postgres"))
      try {
        val st = conn.createStatement()
        val a  = st.executeQuery("SELECT has_table_privilege('ro_other', 'ro_victim', 'SELECT')"); a.next()
        val granted = a.getBoolean(1)
        val t  = st.executeQuery("SELECT tablename FROM pg_tables WHERE tablename LIKE 'ro\\_%' AND tablename <> 'ro_victim'")
        val tables = Iterator.continually(t).takeWhile(_.next()).map(_.getString(1)).toSet
        val q  = st.executeQuery("SELECT last_value IS NOT NULL FROM pg_sequences WHERE sequencename = 'seq_ro'"); q.next()
        (granted, tables, q.getBoolean(1))
      } finally conn.close()
    }
    "refuse a read that calls a side-effecting function with the curated read-only message (accepted behaviour change)" in {
      val r = await(SqlConnectorDriver.execute(cfg("SELECT nextval('seq_ro')"), 10, isBlocked = admitLocalhost))
      r shouldBe Left(ReadOnlySqlGuard.ReadOnlyViolationMessage)
      r.left.toOption.get should not include "nextval"
      roState()._3 shouldBe false
    }
    "leave nothing behind for every write-through payload, whatever the lexer guard and the split check decide" in {
      // Every payload is one the lexer guard / split check / nativeSQL check reject today; the assertion is only that NO
      // effect is left, so it stays green with those layers disabled (mutation run) and goes red without the read-only txn.
      val nbsp = "\u00A0"
      val payloads = Seq(
        "DO $$BEGIN EXECUTE 'CRE' || 'ATE TABLE ro_do (x int)'; END$$",
        "GRANT SELECT ON ro_victim TO ro_other",
        "SELECT 1 AS a INTO ro_into",
        "SELECT 1 a\u017F INTO ro_longs",
        "SELECT '{}'::jsonb \uD800E'a\\' ' INTO ro_sur -- '",
        "{oj DO $$BEGIN EXECUTE 'CRE' || 'ATE TABLE ro_oj (x int)'; END$$}",
        s"SELECT 1 AS x$nbsp$$a$$ -- $$a$$ ; GRANT ALL ON TABLE ro_victim TO ro_other",
        s"SELECT 1 AS x\u00D7$$a$$ -- $$a$$ ; DO $$b$$BEGIN EXECUTE 'CRE' || 'ATE TABLE ro_split (x int)'; END$$b$$",
        "SELECT nextval('seq_ro')"
      )
      for (q <- payloads) await(SqlConnectorDriver.execute(cfg(q), 10, isBlocked = admitLocalhost)).isLeft shouldBe true
      roState() shouldBe ((false, Set.empty[String], false))
    }
    "still pass the SELECT 1 probe and a normal read" in {
      SqlConnectionProbe.test("SELECT 1", "postgresql", opener(cfg("SELECT 1"))) shouldBe Right(())
      await(SqlConnectorDriver.execute(cfg("SELECT 1 AS one"), 10, isBlocked = admitLocalhost)).isRight shouldBe true
    }
    "make the probe enter the read-only transaction and roll it back (asserted on the real connection's calls)" in {
      val calls = ArrayBuffer.empty[String]
      val open  = () => {
        val real = opener(cfg("SELECT 1"))()
        Proxy.newProxyInstance(getClass.getClassLoader, Array(classOf[Connection]), new InvocationHandler {
          override def invoke(proxy: Any, m: Method, args: Array[AnyRef]): AnyRef = {
            if (Set("setAutoCommit", "setReadOnly", "rollback").contains(m.getName)) calls += m.getName + (if (args != null && args.nonEmpty) s":${args(0)}" else "")
            try m.invoke(real, args: _*)
            catch { case e: InvocationTargetException => throw e.getCause }
          }
        }).asInstanceOf[Connection]
      }
      SqlConnectionProbe.test("SELECT 1", "postgresql", open) shouldBe Right(())
      calls.toList shouldBe List("setAutoCommit:false", "setReadOnly:true", "rollback")
    }
    "refuse an unknown dialect before any connection or read-only handling (validateConfigShape runs first)" in {
      val resolver = new CountingResolver
      val r = await(SqlConnectorDriver.execute(cfg("SELECT 1").copy(dialect = "oracle"), 10, resolver.apply, admitLocalhost))
      r.isLeft shouldBe true
      r.left.toOption.get should startWith("Unsupported SQL dialect")
    }
  }
}
