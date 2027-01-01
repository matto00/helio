package com.helio.domain.connectors

import com.helio.domain.model.{DataSourceId, SqlSource, SqlSourceConfig, SqlTlsMode, UserId}
import com.helio.testkit.TempDirectorySupport
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.postgresql.PGResultSetMetaData
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import java.sql.{Connection, DriverManager, SQLException}
import java.time.Instant
import java.util.Properties
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Success, Try, Using}

/** HEL-2346: answers of a real PostgreSQL server, plain and over TLS, with a SCRAM login, at the read's own limits. */
class PgAnswerPostgresSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with TempDirectorySupport {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private val resolveLocal: String => Try[Array[InetAddress]] = _ => Success(Array(InetAddress.getByName("127.0.0.1")))
  private val admitAll: (String, InetAddress) => Boolean       = (_, _) => false

  private lazy val cert = SqlTlsTestCerts.mint(newTempDir("helio-pg-real-"), "pg-real", "localhost", "dns:localhost,ip:127.0.0.1")

  private val Noisy =
    "CREATE FUNCTION noisy(n int) RETURNS int LANGUAGE plpgsql AS " +
      "$$BEGIN FOR i IN 1..n LOOP RAISE NOTICE 'row %', i; END LOOP; RETURN n; END$$"

  private var plain: EmbeddedPostgres = _
  private var tls: EmbeddedPostgres   = _

  override def beforeAll(): Unit = {
    plain = PgScramServer.cluster(None, Seq(Noisy))
    tls = PgScramServer.cluster(Some(cert), Seq(Noisy))
  }

  override def afterAll(): Unit = {
    plain.close()
    tls.close()
  }

  private final class Transport(val name: String, val server: Function0[EmbeddedPostgres], val mode: SqlTlsMode) {
    def config(query: String): SqlSourceConfig =
      SqlSourceConfig("postgresql", "localhost", server().getPort, "postgres", PgScramServer.User, PgScramServer.Password, query, tlsMode = mode)
    def trust: Option[SqlTls.TestTrust] = Option.when(mode == SqlTlsMode.Verify)(cert.testTrust)
    def connect(query: String = "SELECT 1", set: Properties => Unit = _ => ()): Connection =
      SqlConnectorDriver.connect(config(query), resolveLocal, admitAll, testTrustStore = trust,
        getConnection = (url, props) => { set(props); DriverManager.getConnection(url, props) })
    def read(query: String, maxRows: Int = 10000): Either[String, Seq[Map[String, JsValue]]] = {
      val done = SqlConnectorDriver.readOn(config(query), maxRows, SqlReadCaps.default, null, SqlRowsClaim.default)(() => connect(query))
      Await.result(done, 60.seconds).left.map(SqlFailureMessage(_))
    }
  }

  private val transports = Seq(
    new Transport("plain", () => plain, SqlTlsMode.Insecure),
    new Transport("TLS, insecure", () => tls, SqlTlsMode.Insecure),
    new Transport("TLS, verify", () => tls, SqlTlsMode.Verify)
  )

  private def statement[T](conn: Connection)(body: => T): T = PgAnswerStatement.around(conn, null, SqlReadCaps.default)(body)

  transports.foreach { transport =>
    s"A real PostgreSQL server (${transport.name})" should {

      "use TLS as the source says" in {
        val conn = transport.connect()
        try {
          val rs = conn.createStatement().executeQuery("SELECT ssl FROM pg_stat_ssl WHERE pid = pg_backend_pid()")
          rs.next()
          rs.getBoolean(1) shouldBe (transport.name != "plain")
        } finally conn.close()
      }

      "give 500 rows of 1,664 columns" in {
        val columns = (1 to PgAnswerLimits.MaxColumns).map(i => s"true AS c$i").mkString(", ")
        val rows    = transport.read(s"SELECT $columns FROM generate_series(1, 500)").map(identity)
        rows.map(_.size) shouldBe Right(500)
        rows.map(_.last.size) shouldBe Right(PgAnswerLimits.MaxColumns)
        rows.map(_.last(s"c${PgAnswerLimits.MaxColumns}")) shouldBe Right(JsBoolean(true))
      }

      "give rows over several fetches, of whole numbers, decimals and dates" in {
        val rows = transport.read("SELECT g, g::numeric / 7 AS n, DATE '2026-01-02' AS d, repeat('y', 100) AS t FROM generate_series(1, 2100) g")
        rows.map(_.size) shouldBe Right(2100)
        rows.map(_.last("g")) shouldBe Right(JsNumber(2100))
      }

      "give a cell just under the fetch limit" in {
        val length = 32 * 1024 * 1024 - 64
        transport.read(s"SELECT repeat('x', $length) AS t").map(_.head("t").asInstanceOf[JsString].value.length) shouldBe Right(length)
      }

      "report a long error as the server's own" in {
        val conn = transport.connect()
        try {
          val failure = statement(conn)(intercept[SQLException](conn.createStatement().executeQuery("SELECT repeat('a', 300000)::int")))
          failure.getSQLState shouldBe "22P02"
        } finally conn.close()
      }

      "give the rows of a query that raises many notices, and one very long one" in {
        transport.read("SELECT noisy(20000) AS n").map(_.size) shouldBe Right(1)
        transport.read("SELECT noisy(1) AS n, repeat('z', 10) AS t").map(_.size) shouldBe Right(1)
        val conn = transport.connect()
        try {
          conn.createStatement().execute("CREATE TEMP TABLE t (x int)")
          val long = conn.createStatement()
          long.execute("DO $$BEGIN RAISE NOTICE '%', repeat('n', 3000000); END$$")
          Option(long.getWarnings) shouldBe None
          Option(conn.getWarnings) shouldBe None
        } finally conn.close()
      }

      "cancel a statement through a second connection" in {
        val conn = transport.connect()
        try statement(conn) {
          val sleeping = conn.createStatement()
          val cancel = Future {
            Using.resource(transport.server().getPostgresDatabase.getConnection) { admin =>
              val running = admin.createStatement()
              def started = {
                val rs = running.executeQuery("SELECT count(*) FROM pg_stat_activity WHERE state = 'active' AND query = 'SELECT pg_sleep(20)'")
                rs.next()
                rs.getInt(1) > 0
              }
              val giveUp = System.nanoTime() + 10.seconds.toNanos
              while (!started && System.nanoTime() < giveUp) Thread.sleep(10)
              sleeping.cancel()
            }
          }
          intercept[SQLException](sleeping.executeQuery("SELECT pg_sleep(20)")).getSQLState shouldBe "57014"
          Await.result(cancel, 10.seconds)
        } finally conn.close()
      }

      "answer a second read on the same pooled connection" in {
        val made     = ArrayBuffer.empty[Connection]
        val registry = new SqlPoolRegistry(opener = (c, r, b) => {
          val conn = SqlConnectorDriver.connect(c, r, b, testTrustStore = transport.trust)
          made.synchronized(made += conn)
          conn
        })
        val source = SqlSource(DataSourceId("s-pg-real"), "orders", UserId("u-pg-real"), Instant.now(), Instant.now(),
          transport.config("SELECT pg_backend_pid() AS v"))
        def read() = Await.result(SqlConnectorDriver.executePooled(source, 10, resolveLocal, admitAll, registry), 30.seconds)
        val first = read()
        first.map(_.size) shouldBe Right(1)
        read() shouldBe first
        made.size shouldBe 1
        made.head.close()
      }

      "keep arrays as text when a statement is repeated past the driver's binary threshold" in {
        val conn = transport.connect()
        try statement(conn) {
          conn.setAutoCommit(false)
          val prepared = conn.prepareStatement(
            "SELECT ?::int AS i, ARRAY[6,2] AS a, ARRAY['x','y'] AS s, 1234567.5::numeric AS n, DATE '2026-01-02' AS d, " +
              "9999999999::int8 AS b, 1.5::float8 AS f, TIMESTAMP '2026-01-02 03:04:05.5' AS ts, TIMESTAMPTZ '2026-01-02 03:04:05+00' AS tz, " +
              "decode('0102', 'hex') AS y, '00000000-0000-0000-0000-000000000001'::uuid AS u, TIME '01:02:03' AS tm")
          prepared.setInt(1, 7)
          val reads = (1 to 12).map { _ =>
            val rs = prepared.executeQuery()
            rs.next()
            val meta = rs.getMetaData.asInstanceOf[PGResultSetMetaData]
            ((1 to 12).map(i => if (i == 10) rs.getBytes(i).toSeq.toString else rs.getString(i)), meta.getFormat(1), meta.getFormat(2))
          }
          reads.map(_._1).distinct should have size 1
          reads.head._1.slice(1, 3) shouldBe Seq("{6,2}", "{x,y}")
          reads.last._2 shouldBe 1 // the numbers did turn binary
          reads.map(_._3).distinct shouldBe Seq(0)
        } finally conn.close()
      }
    }
  }

  "A SCRAM login over TLS" should {
    "bind to the channel through the checked socket" in {
      val conn = transports.last.connect(set = _.setProperty("channelBinding", "require"))
      try conn.isValid(5) shouldBe true
      finally conn.close()
    }
  }
}
