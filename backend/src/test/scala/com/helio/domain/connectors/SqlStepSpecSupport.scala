package com.helio.domain.connectors

import com.helio.domain.model.{DataSourceId, SqlSource, SqlSourceConfig, UserId}
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{FakeMysqlLogin, FakeMysqlServer, SqlGateProxy}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.matchers.should.Matchers
import org.scalatest.Suite

import java.sql.Connection
import java.time.Instant
import scala.concurrent.duration._

/** HEL-2264: fixtures of the specs of the limits on an open connection: a [[SqlGateProxy]] in front of a real embedded PostgreSQL or
 *  of the fake MySQL server. */
trait SqlStepSpecSupport extends SqlDeadlineSpecSupport { self: Suite with Matchers =>

  private var started: Option[EmbeddedPostgres] = None

  protected lazy val postgres: EmbeddedPostgres = {
    val pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
    started = Some(pg)
    pg
  }

  override def afterAll(): Unit = { started.foreach(_.close()); super.afterAll() }

  /** The one place these specs hand short limits to the driver. */
  protected def caps(connect: FiniteDuration, step: FiniteDuration): SqlReadCaps =
    SqlReadCaps.default.copy(connectLimit = connect, stepLimit = step)

  protected def holder(step: FiniteDuration): ConnectSockets = new ConnectSockets(step)

  protected def configFor(dialect: String, port: Int, query: String = "SELECT 1"): SqlSourceConfig =
    dialect match {
      case "postgresql" => config(dialect, port).copy(database = "postgres", user = "postgres", password = "postgres", query = query)
      case _            => config(dialect, port).copy(query = query)
    }

  /** `body` with a proxy in front of the dialect's server; a mysql server logs the client in, so that `SELECT 1` has a row. */
  protected def behindProxy[T](dialect: String, fake: => FakeMysqlServer = loginServer())(body: (SqlGateProxy, Option[FakeMysqlServer]) => T): T = {
    val server = Option.when(dialect == "mysql")(fake)
    val proxy  = new SqlGateProxy(server.fold(postgres.getPort)(_.port))
    try body(proxy, server)
    finally { proxy.close(); server.foreach(_.close()) }
  }

  protected def loginServer(): FakeMysqlServer = new FakeMysqlServer(loopback, login = Some(new FakeMysqlLogin.NativePassword("pw")))

  protected def open(cfg: SqlSourceConfig, limits: SqlReadCaps): Connection =
    SqlConnectorDriver.connect(cfg, resolveLoopback, SqlDeadlineSeam.admit, caps = limits)

  protected def pooledRegistry(limits: SqlReadCaps): SqlPoolRegistry =
    new SqlPoolRegistry(opener = (c, r, b) => SqlConnectorDriver.connect(c, r, b, caps = limits))

  protected def sourceOf(cfg: SqlSourceConfig): SqlSource = SqlSource(DataSourceId("s-step"), "n", UserId("u-step"), Instant.now(), Instant.now(), cfg)
}
