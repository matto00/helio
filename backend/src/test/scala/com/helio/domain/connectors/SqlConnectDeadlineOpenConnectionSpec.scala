package com.helio.domain.connectors

import com.helio.domain.model.{DataSourceId, SqlSource, SqlSourceConfig, UserId}
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{SqlStallServer, SqlTestTls}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.Await

/** HEL-2256: the deadline is for opening a connection only. An open connection has no time limit from it, and a connect that is stuck
 *  holds up no other source. Real embedded PostgreSQL. */
class SqlConnectDeadlineOpenConnectionSpec extends AnyWordSpec with Matchers with SqlDeadlineSpecSupport {

  private var pg: EmbeddedPostgres = _

  override def beforeAll(): Unit = { super.beforeAll(); pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder()) }
  override def afterAll(): Unit = { pg.close(); super.afterAll() }

  private val Limit = 1.second

  private def real(query: String): SqlSourceConfig =
    SqlTestTls.insecure(SqlSourceConfig("postgresql", Host, pg.getPort, "postgres", "postgres", "postgres", query))

  private def source(id: String, cfg: SqlSourceConfig) = SqlSource(DataSourceId(id), "n", UserId("u-open"), Instant.now(), Instant.now(), cfg)

  "a query longer than the connection deadline" should {

    // A def: the database's port is known only once `beforeAll` has started it.
    def long = real("SELECT pg_backend_pid() AS v, pg_sleep(1.6)::text AS slept")

    "succeed on a new connection" in {
      val (_, claim) = newClaim()
      Await.result(SqlDeadlineSeam.read(long, Limit, resolveLoopback, claim), 15.seconds).map(_.size) shouldBe Right(1)
    }

    "succeed on a new pooled connection and again on the reused one" in {
      val registry = new SqlPoolRegistry(opener = (c, r, b) => SqlConnectorDriver.connect(c, r, b))
      try {
        def once() = {
          val (_, claim) = newClaim()
          Await.result(SqlDeadlineSeam.pooled(source("s-long", long), Limit, resolveLoopback, registry, claim), 15.seconds)
        }
        val first = once()
        first.map(_.size) shouldBe Right(1)
        once().map(_.map(_("v"))) shouldBe first.map(_.map(_("v")))
      } finally registry.closeAll()
    }
  }

  "a stuck connect of one source" should {
    "not delay a borrow of another" in {
      val silent = new SqlStallServer("postgresql", SqlStallServer.Silent)
      val registry = new SqlPoolRegistry(opener = (c, r, b) => SqlConnectorDriver.connect(c, r, b))
      try {
        val (_, stuckClaim) = newClaim()
        val stuck = SqlDeadlineSeam.pooled(source("s-stuck", config("postgresql", silent.port)), 5.seconds, resolveLoopback, registry, stuckClaim)
        Thread.sleep(300)
        val (_, claim) = newClaim()
        val (result, took) = bounded(3.seconds)(
          SqlDeadlineSeam.pooled(source("s-other", real("SELECT 1 AS v")), 5.seconds, resolveLoopback, registry, claim))
        result.map(_.size) shouldBe Right(1)
        took should be < 3.seconds
        stuck.isCompleted shouldBe false
        Await.result(stuck, 10.seconds) shouldBe Left(ReadFailed)
      } finally { registry.closeAll(); silent.close() }
    }
  }
}
