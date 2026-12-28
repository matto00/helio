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

/** HEL-1012 R1 (SQL variant) and R2, against a real database: a SQL source's `rowCap` reaches the driver's `maxRows + 1` probe, and a source with
 *  none still stops at exactly 1000. */
class SqlSourceRowCapSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var embeddedPostgres: EmbeddedPostgres = _

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
  private val engine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), sqlIsBlocked = admitLocalhost)

  override def beforeAll(): Unit = embeddedPostgres = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
  override def afterAll(): Unit  = embeddedPostgres.close()

  private def source(total: Int, rowCap: Option[Int]): SqlSource =
    SqlSource(
      DataSourceId("ds-sql-cap"), "sql-cap", UserId("00000000-0000-0000-0000-000000000001"), Instant.now(), Instant.now(),
      SqlTestTls.insecure(SqlSourceConfig("postgresql", "localhost", embeddedPostgres.getPort, "postgres", "postgres", "postgres", s"SELECT * FROM generate_series(1, $total) AS n", rowCap))
    )

  "a SQL source" should {
    "return more than 1000 rows with a rowCap above 1000, untruncated (R1 SQL)" in {
      val (rows, stats) = Await.result(engine.loadRowsWithStats(source(1500, Some(2000)), null), 10.seconds)
      rows should have size 1500
      stats.truncated shouldBe false
      stats.rowCap shouldBe 2000
    }

    "truncate at its rowCap and report that cap" in {
      val (rows, stats) = Await.result(engine.loadRowsWithStats(source(1500, Some(1200)), null), 10.seconds)
      rows should have size 1200
      stats.truncated shouldBe true
      stats.rowCap shouldBe 1200
    }

    "cap at exactly 1000 with no rowCap (R2 SQL)" in {
      val (rows, stats) = Await.result(engine.loadRowsWithStats(source(1001, None), null), 10.seconds)
      rows should have size 1000
      stats.truncated shouldBe true
      stats.rowCap shouldBe 1000
    }

    "fail the read naming the source and the ceiling for a stored rowCap over it (R3b SQL)" in {
      val ex = intercept[SourceReadLimitException](Await.result(engine.loadRowsWithStats(source(10, Some(25001)), null), 10.seconds))
      ex.getMessage should (include("sql-cap") and include("25000"))
    }
  }
}
