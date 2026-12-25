package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.SqlSourceConfig
import com.helio.testsupport.SqlTestTls
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.sql.{Connection, DriverManager}
import java.util.Properties
import java.util.concurrent.Executors
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}
import scala.util.Success

/** HEL-2256: a driver error raised inside the real drivers' own connect is an ordinary connection failure, and the socket is closed. */
class SqlDriverErrorConnectSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val pool = Executors.newFixedThreadPool(2)
  private implicit val ec: ExecutionContext = ExecutionContext.fromExecutor(pool)
  override def afterAll(): Unit = { pool.shutdownNow(); () }

  private val loopback = InetAddress.getByName("127.0.0.1")

  private def cfg(dialect: String, port: Int): SqlSourceConfig =
    SqlTestTls.insecure(SqlSourceConfig(dialect, "db.driver-error.invalid", port, "db", "user", "pw", "SELECT 1"))

  private def withDriverError(dialect: String)(url: String, props: Properties): Connection = {
    if (dialect == "postgresql") props.setProperty("sslfactory", classOf[DriverErrorSslFactory].getName)
    else {
      props.setProperty("authenticationPlugins", classOf[DriverErrorAuthPlugin].getName)
      props.setProperty("defaultAuthenticationPlugin", classOf[DriverErrorAuthPlugin].getName)
    }
    DriverManager.getConnection(url, props)
  }

  private def open(dialect: String, port: Int): Connection =
    SqlConnectorDriver.connect(cfg(dialect, port), _ => Success(Array(loopback)), (_, _) => false, getConnection = withDriverError(dialect))

  /** Caught here so the assertion reports it. */
  private def caught[T](body: => T): Either[Throwable, T] =
    try Right(body)
    catch { case t: Throwable => Left(t) }

  private def withServer[T](dialect: String)(body: HeldSocketServer => T): T = {
    val server = new HeldSocketServer(dialect)
    try body(server)
    finally server.close()
  }

  Seq("postgresql", "mysql").foreach { dialect =>
    s"a driver error inside the $dialect driver's connect" should {

      "leave connect as an ordinary failure and close the socket" in withServer(dialect) { server =>
        val failure = caught(open(dialect, server.port)).left.toOption.get
        failure shouldBe a[RuntimeException]
        server.clientClosed shouldBe true
      }

      "fail a read with the curated message, release the rows claim and close the socket" in withServer(dialect) { server =>
        val rows  = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes)
        val claim = SqlRowsClaim(rows, () => ClaimBudget.requestDeadline(1.second))
        val read  = SqlConnectorDriver.readOn(cfg(dialect, server.port), 10, SqlReadCaps.default, null, claim)(() => open(dialect, server.port))
        Await.result(read, 8.seconds).left.map(SqlFailureMessage(_)) shouldBe Left("SQL execution failed")
        rows.inUse shouldBe 0L
        server.clientClosed shouldBe true
      }

      "fail a connection test with the curated message and close the socket" in withServer(dialect) { server =>
        caught(SqlConnectionProbe.test("SELECT 1", dialect, () => open(dialect, server.port))) shouldBe
          Right(Left("SQL connection failed"))
        server.clientClosed shouldBe true
      }
    }

    s"a driver error from the $dialect socket factory during connect" should {

      // Raised by the connect-time predicate, before any TCP connect, so there is no connected socket to watch here.
      def openRaising(port: Int): Connection =
        SqlConnectorDriver.connect(
          cfg(dialect, port),
          _ => Success(Array(loopback)),
          (_, _) => false,
          connectIsBlocked = Some(_ => throw new NoClassDefFoundError("fake driver"))
        )

      "be an ordinary failure for connect, a read and a connection test" in withServer(dialect) { server =>
        caught(openRaising(server.port)).left.toOption.get shouldBe a[RuntimeException]

        val rows  = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes)
        val claim = SqlRowsClaim(rows, () => ClaimBudget.requestDeadline(1.second))
        val read  = SqlConnectorDriver.readOn(cfg(dialect, server.port), 10, SqlReadCaps.default, null, claim)(() => openRaising(server.port))
        Await.result(read, 8.seconds).left.map(SqlFailureMessage(_)) shouldBe Left("SQL execution failed")
        rows.inUse shouldBe 0L

        caught(SqlConnectionProbe.test("SELECT 1", dialect, () => openRaising(server.port))) shouldBe Right(Left("SQL connection failed"))
      }
    }
  }
}
