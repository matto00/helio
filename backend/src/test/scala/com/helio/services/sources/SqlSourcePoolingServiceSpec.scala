package com.helio.services.sources

import com.helio.api.protocols.sources.{SqlCreateSourceRequest, SqlInferRequest, SqlSourceConfigPayload}
import com.helio.domain.connectors.{RestApiConnectorDriver, SqlPoolRegistry}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport, VerifiedEmbeddedPostgres}
import com.helio.testsupport.{SqlTestTls, UserSeeding}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json._

import java.net.InetAddress
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}
import scala.util.Try

/** HEL-534 tasks 2.3 and 2.4: the real callers of a SAVED postgresql source (preview, refresh, the source-sample read) reuse
 *  one physical connection; infer, test-connection and create-time sampling never pool; deleting a source closes its pool.
 *  An idle pooled connection is observable on the server as a backend that is `idle` with last query `DISCARD ALL`
 *  (the reset on return); the unpooled paths close their connection, so none is left. */
class SqlSourcePoolingServiceSpec extends AnyWordSpec with Matchers with HelioRouteTest with TempDirectorySupport with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private var embedded: EmbeddedPostgres           = _
  private var db: JdbcBackend.Database             = _
  private var repo: DataSourceRepository           = _
  private var sources: SourceService               = _
  private var dataSources: DataSourceService       = _
  private var sampler: SourceSampleService         = _

  private val owner = UserId(UUID.randomUUID().toString)
  private val user  = AuthenticatedUser(owner)
  private val registry = SqlPoolRegistry.default

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
  private val realResolve: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost

  override def beforeAll(): Unit = {
    embedded = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embedded.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(embedded.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    repo        = new DataSourceRepository(new DbContext(db, db))
    sources     = new SourceService(repo, new RestApiConnectorDriver(), sqlIsBlocked = admitLocalhost)
    dataSources = new DataSourceService(repo, new LocalFileSystem(newTempDir("sql-pooling-service")), isBlocked = admitLocalhost)
    sampler     = new SourceSampleService(repo, new LocalFileSystem(newTempDir("sql-pooling-sample")), null, typedSystem, realResolve, admitLocalhost, null, null)
  }

  override def afterAll(): Unit = {
    registry.closeAll()
    db.close(); embedded.close()
    super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 20.seconds)

  private val PidQuery = "SELECT pg_backend_pid() AS pid"

  private def config(query: String = PidQuery) = SqlTestTls.insecure(SqlSourceConfig("postgresql", "localhost", embedded.getPort, "postgres", "postgres", "postgres", query))

  private def saved(): SqlSource = {
    val now = Instant.now()
    await(repo.insert(SqlSource(DataSourceId(UUID.randomUUID().toString), "pooled", owner, now, now, config()), user)).asInstanceOf[SqlSource]
  }

  /** Backends that are idle after a pooled read returned (last statement: the reset's `DISCARD ALL`). */
  private def idlePooledBackends(): Int = {
    val c = embedded.getPostgresDatabase.getConnection
    try {
      val rs = c.createStatement().executeQuery("SELECT count(*) FROM pg_stat_activity WHERE datname = 'postgres' AND state = 'idle' AND query = 'DISCARD ALL'")
      rs.next(); rs.getInt(1)
    } finally c.close()
  }

  /** (pid, backend_start, query_start) of the idle pooled backends (last statement the reset's `DISCARD ALL`). */
  private def pooledBackends(): List[(Int, String, String)] = {
    val c = embedded.getPostgresDatabase.getConnection
    try {
      val rs = c.createStatement().executeQuery(
        "SELECT pid, backend_start::text, query_start::text FROM pg_stat_activity WHERE datname = 'postgres' AND state = 'idle' AND query = 'DISCARD ALL'")
      Iterator.continually(rs).takeWhile(_.next()).map(r => (r.getInt(1), r.getString(2), r.getString(3))).toList
    } finally c.close()
  }

  private def waitUntil(cond: => Boolean): Boolean = {
    val deadline = System.currentTimeMillis() + 5000
    while (!cond && System.currentTimeMillis() < deadline) Thread.sleep(25)
    cond
  }

  private def pidOf(row: JsValue): Long = row.asJsObject.fields("pid") match { case JsNumber(n) => n.toLong; case o => fail(s"pid was $o") }

  private def freshRegistry(): Unit = { registry.sweep(); waitUntil(idlePooledBackends() == 0) }

  "saved-source reads" should {
    "reuse one physical connection across two previews and two refreshes" in {
      val src = saved()
      val p1  = await(sources.preview(src.id, user)).toOption.get.rows.map(pidOf).head
      val p2  = await(sources.preview(src.id, user)).toOption.get.rows.map(pidOf).head
      p1 shouldBe p2
      val before = pooledBackends()
      before.map(_._1) shouldBe List(p1.toInt)
      await(sources.refresh(src.id, user)).isRight shouldBe true
      await(sources.refresh(src.id, user)).isRight shouldBe true
      // two refreshes ran on the pooled backend: same pid and backend_start (no new connection), query_start advanced
      val after = pooledBackends()
      after.map(r => (r._1, r._2)) shouldBe before.map(r => (r._1, r._2))
      after.head._3 should not be before.head._3
      registry.idleCount(src.id) shouldBe 1
      val pidAfter = await(sources.preview(src.id, user)).toOption.get.rows.map(pidOf).head
      pidAfter shouldBe p1
      registry.evict(src.id)
    }

    "reuse one physical connection across two source-sample reads (the engine fetch)" in {
      val src = saved()
      def pid() = await(sampler.sample(src.id, user)).toOption.get.rows.map(r => pidOf(r)).head
      val a = pid(); val b = pid()
      a shouldBe b
      registry.idleCount(src.id) shouldBe 1
      registry.evict(src.id)
    }
  }

  "unsaved-config reads" should {
    "open a fresh connection and create no pool for infer, test-connection and create-time sampling" in {
      freshRegistry()
      val before  = registry.poolCount
      val payload = SqlTestTls.insecure(SqlSourceConfigPayload("postgresql", "localhost", embedded.getPort, "postgres", "postgres", "postgres", "SELECT 1 AS one"))
      await(sources.inferSql(SqlInferRequest(DataSourceKind.Sql, payload))).isRight shouldBe true
      await(sources.testSql(SqlInferRequest(DataSourceKind.Sql, payload))).isRight shouldBe true
      await(sources.createSql(SqlCreateSourceRequest("created", DataSourceKind.Sql, payload), user)).isRight shouldBe true
      registry.poolCount shouldBe before
      idlePooledBackends() shouldBe 0
    }
  }

  "DataSourceService.delete" should {
    "close the deleted source's pooled connection" in {
      val src = saved()
      await(sources.preview(src.id, user)).isRight shouldBe true
      registry.idleCount(src.id) shouldBe 1
      val idleBefore = idlePooledBackends()
      idleBefore should be >= 1
      await(dataSources.delete(src.id, user)).isRight shouldBe true
      registry.idleCount(src.id) shouldBe 0
      waitUntil(idlePooledBackends() == idleBefore - 1) shouldBe true
    }
  }
}
