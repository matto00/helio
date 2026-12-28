package com.helio.domain.engine

import com.helio.domain.model.{DataSourceId, SqlSource, SqlSourceConfig, UserId}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.sources.ContentSourceSupport
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.SqlTestTls
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.nio.file.Paths
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext}

/** HEL-1963 design D5 through the engine's own SQL arm: a SQL root refused by a read limit fails the read with a `SourceReadLimitException`
 *  naming the source (which the run, dry-run and sample paths already surface), not the `IllegalArgumentException` the arm makes of a `Left`
 *  (that one is reported as "Pipeline execution failed"). */
class SqlSourceReadLimitEngineSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var embeddedPostgres: EmbeddedPostgres = _

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
  private val engine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), sqlIsBlocked = admitLocalhost)

  override def beforeAll(): Unit = embeddedPostgres = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
  override def afterAll(): Unit  = embeddedPostgres.close()

  private def source(query: String, rowCap: Option[Int]): SqlSource =
    SqlSource(
      DataSourceId("ds-sql-limit"), "orders-db", UserId("00000000-0000-0000-0000-000000000001"), Instant.now(), Instant.now(),
      SqlTestTls.insecure(SqlSourceConfig("postgresql", "localhost", embeddedPostgres.getPort, "postgres", "postgres", "postgres", query, rowCap))
    )

  "a SQL root refused by a read limit" should {
    "fail naming the source when one value is over the fetch limit" in {
      val ex = intercept[SourceReadLimitException](
        Await.result(engine.loadRowsWithStats(source("select repeat(md5('w3'), 3276800) as t", None), null), 30.seconds))
      ex.getMessage should startWith("""Source "orders-db": """ + SourceReadLimits.SqlPostgresFetchPrefix)
    }

    "fail naming the source when the read passes the per-read budget" in {
      val wide = (0 until 4).map(c => s"repeat(md5(g::text || '$c'), 128) as c$c").mkString(", ")
      val ex = intercept[SourceReadLimitException](
        Await.result(engine.loadRowsWithStats(source(s"select $wide from generate_series(1, 25001) g", Some(25000)), null), 60.seconds))
      ex.getMessage should startWith("""Source "orders-db": """ + SourceReadLimits.SqlBudgetPrefix)
    }
  }
}
