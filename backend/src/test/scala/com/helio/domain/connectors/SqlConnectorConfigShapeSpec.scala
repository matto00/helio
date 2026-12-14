package com.helio.domain.connectors

import com.helio.domain.model.SqlSourceConfig
import com.helio.testsupport.AcceptRecordingListener
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext}
import scala.jdk.CollectionConverters._
import scala.util.{Success, Try}

class SqlConnectorConfigShapeSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  // `.invalid` (RFC 6761) never resolves to a public address, so a regression that did resolve could not reach the internet.
  private def cfg(dialect: String = "postgresql", database: String = "app", host: String = "db.example.invalid", port: Int = 5432) =
    SqlSourceConfig(dialect, host, port, database, "u", "p", "SELECT 1")

  /** A "must not be asked" resolver: records every host it is asked about (thread-safe: `execute` and `testConnection` call
   *  it on the ExecutionContext) and answers only loopback, so even a regression that dials can only reach this machine. */
  private final class RecordingResolver {
    private val calls = new ConcurrentLinkedQueue[String]()
    val resolve: String => Try[Array[InetAddress]] = host => {
      calls.add(host)
      Success(Array(InetAddress.getLoopbackAddress))
    }
    def asked: List[String] = calls.asScala.toList
  }

  "SqlConnectorDriver.validateConfigShape" should {
    Seq("postgresql", "mysql").foreach(d => s"accept dialect $d" in { SqlConnectorDriver.validateConfigShape(cfg(dialect = d)) shouldBe Right(()) })

    Seq("oracle", "mssql", "sqlite", "", "PostgreSQL", "postgres", "mysql ").foreach { d =>
      s"refuse dialect '$d' naming the supported dialects" in {
        val Left(msg) = SqlConnectorDriver.validateConfigShape(cfg(dialect = d))
        msg should include("postgresql")
        msg should include("mysql")
      }
    }

    Seq("app", "my-db_1.x$", "A1").foreach(db => s"accept database '$db'" in { SqlConnectorDriver.validateConfigShape(cfg(database = db)) shouldBe Right(()) })

    Seq(
      "x?socketFactory=javax.net.DefaultSocketFactory",
      "x&y=1",
      "x;y",
      "a/b",
      "a#b",
      "a%20b",
      "a b",
      "a=b",
      "",
      "app\n",
      "app\r\n"
    ).foreach { db =>
      s"refuse database ${db.replace("\n", "\\n").replace("\r", "\\r")}" in {
        SqlConnectorDriver.validateConfigShape(cfg(database = db)).isLeft shouldBe true
      }
    }
  }

  "SqlConnectorDriver.connect" should {
    "refuse an unknown dialect with a typed refusal, before resolving the host and opening no connection" in {
      val listener = AcceptRecordingListener.start()
      val resolver = new RecordingResolver
      try {
        // Captured, not intercepted: an inline intercept would end the test before the listener and resolver assertions
        // whenever a regression dials (a dial fails with a communications or TLS exception, never a SqlConfigRefusedException).
        val outcome = Try(SqlConnectorDriver.connect(cfg(dialect = "oracle", host = "localhost", port = listener.port), resolver.resolve, (_, _) => false))
        outcome.foreach(_.close()) // a connection must never be returned; close it so a regression leaks nothing
        // HEL-1341 D4: sentinel-identified barrier -- nothing but the sentinel was ever accepted.
        val (accepted, sentinelPort) = listener.acceptedThroughSentinel()
        accepted shouldBe List(sentinelPort)
        // The shape check runs before resolution: the resolver was never asked.
        resolver.asked shouldBe Nil
        val failure = outcome.failed.get
        failure shouldBe a[SqlConfigRefusedException]
        failure.getMessage should include("postgresql, mysql")
      } finally listener.close()
    }

    // One test per entry point so a wrong message from one never hides the other; each matches its Either explicitly so a
    // non-Left fails with the unexpected value instead of a bare MatchError.
    "surface the dialect refusal verbatim from execute, never resolving the host" in {
      val resolver = new RecordingResolver
      Await.result(SqlConnectorDriver.execute(cfg(dialect = "oracle"), 10, resolver.resolve), 5.seconds) match {
        case Left(msg) => msg should include("Unsupported SQL dialect 'oracle'")
        case other     => fail(s"expected execute to refuse the dialect, got $other")
      }
      resolver.asked shouldBe Nil
    }

    "surface the dialect refusal verbatim from testConnection, never resolving the host" in {
      val resolver = new RecordingResolver
      Await.result(SqlConnectorDriver.testConnection(cfg(dialect = "oracle"), ConnectorResolveContext.Internal, resolver.resolve), 5.seconds) match {
        case Left(msg) => msg should include("postgresql, mysql")
        case other     => fail(s"expected testConnection to refuse the dialect, got $other")
      }
      resolver.asked shouldBe Nil
    }

    // Hosts the charset pattern refuses, and hosts it lets through that the URI constructor or round-trip then refuses.
    val charsetRefused = Seq("a?b", "a/b", "a#b", "u@h", "a b")
    val uriRefused     = Seq("h:5432", "h\n")

    "refuse hosts that could carry URL syntax before resolving them, naming the branch" in {
      (charsetRefused ++ uriRefused).foreach { h =>
        val resolver = new RecordingResolver
        val result   = SqlConnectorDriver.checkConfigEgress(cfg(host = h), resolver.resolve)
        withClue(s"host '${h.replace("\n", "\\n")}': ") {
          resolver.asked shouldBe Nil
          // Explicit match, inside withClue: a non-Left must fail with the host clue (a MatchError would not carry it).
          result match {
            case Left(msg) =>
              msg should startWith("Egress refused: Invalid host:")
              if (charsetRefused.contains(h)) msg should include("contains a disallowed character")
              else msg should not include "contains a disallowed character"
            case other => fail(s"expected an Invalid-host refusal, got $other")
          }
        }
      }
    }
  }

  "SqlConnectorDriver.buildJdbcUrl" should {
    "throw a typed refusal for an unsupported dialect" in {
      intercept[SqlConfigRefusedException](SqlConnectorDriver.buildJdbcUrl(cfg(dialect = "oracle")))
    }
  }
}
