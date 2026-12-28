package com.helio.services.sources

import com.helio.api.protocols.sources.SourceSampleResponse
import com.helio.api.routes.ServiceResponse
import com.helio.domain.connectors.{ClaimBudget, RowsHold, WeightedReadPool}
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model._
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport, VerifiedEmbeddedPostgres}
import com.helio.testsupport.{TogetherCases, TogetherCasesSupport}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1987 task 2.6: the sample against a rows pool held FULL, with the real wait bounds (the 10 s request budget, no injected short wait) and Pekko's
 *  real 20 s request timeout. Each kind of source (CSV, dataset, SQL) answers the curated busy refusal as `503` with `Retry-After` after about 10 s,
 *  and through a BOUND HTTP server the client receives it as an HTTP 503 with the `Retry-After` header and the curated body, before 20 s. */
class SourceRowsSampleBusySpec extends AnyWordSpec with Matchers with HelioRouteTest with TempDirectorySupport with BeforeAndAfterAll
    with TogetherCasesSupport {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private val owner = UserId("00000000-0000-0000-0000-000000000001")
  private val user  = AuthenticatedUser(owner)
  private val now   = Instant.parse("2026-12-06T12:00:00Z")
  private val clock = new Clock { def now(): Instant = SourceRowsSampleBusySpec.this.now }
  private val baseDir    = newTempDir("sample-busy")
  private val fileSystem = new LocalFileSystem(baseDir)

  private var pg: EmbeddedPostgres = _
  override def beforeAll(): Unit = pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
  override def afterAll(): Unit  = { pg.close(); super.afterAll() }

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  private val datasetRows = JsObject(
    "columns" -> JsArray(JsObject("name" -> JsString("a"))),
    "rows"    -> JsArray((1 to 50).map(i => JsArray(JsNumber(i))).toVector))

  // Written once: the two tests run at the same time and both read it.
  private lazy val csv = { Files.write(baseDir.resolve("s.csv"), ("id,name\n" + (1 to 50).map(i => s"$i,n$i").mkString("\n") + "\n").getBytes(StandardCharsets.UTF_8)); CsvSource(DataSourceId("csv"), "csv-src", owner, now, now, CsvSourceConfig("s.csv")) }
  private def ds   = DatasetSource(DataSourceId("ds"), "ds-src", owner, now, now)
  private def sql   = SqlSource(DataSourceId("sql"), "sql-src", owner, now, now, SqlSourceConfig("postgresql", "localhost", pg.getPort, "postgres", "postgres", "postgres", "select g from generate_series(1, 20) g"))

  private def repoOf(source: DataSource) = new DataSourceRepository(null)(executor) {
    override def findByIdOwned(id: DataSourceId, u: AuthenticatedUser): Future[Option[DataSource]] = Future.successful(if (id == source.id) Some(source) else None)
    override def readDatasetRows(id: DataSourceId): Future[Option[JsObject]] = Future.successful(Some(datasetRows))
  }

  private def fullPool(): (WeightedReadPool, RowsHold) = {
    val pool   = new WeightedReadPool(64L * 1024 * 1024)
    val filler = new RowsHold(pool, ClaimBudget.perClaim(5.seconds))
    Await.result(filler.claim(pool.capacity), 5.seconds) shouldBe true
    (pool, filler)
  }

  private def serviceOver(source: DataSource, pool: WeightedReadPool) =
    new SourceSampleService(repoOf(source), fileSystem, null, typedSystem, ContentSourceSupport.defaultResolveHost, admitLocalhost, null, null, clock, rowsPool = pool)

  // Each test waits out the request budget over a pool of its own, so the two are started together.
  private val together = new TogetherCases(limit = 45.seconds)

  "The sample against a full rows pool, at the real bounds" should {
    "answer 503 with Retry-After and the curated message after the 10 s request budget, for a CSV, a dataset and a SQL source".startedWith(together) {
      val (pool, filler) = fullPool()
      val t0 = System.nanoTime()
      val sources: Seq[DataSource] = Seq(csv, ds, sql)
      val results: Seq[(DataSource, Future[Either[ServiceError, SourceSampleResponse]])] =
        sources.map(s => (s, serviceOver(s, pool).sample(s.id, user)))
      results.foreach { case (s, f) =>
        Await.result(f, 18.seconds) match {
          case Left(ServiceError.ServiceUnavailable(msg, retry)) =>
            withClue(s"${s.name}: ") { msg should include(SourceReadLimits.SourceRowsBusyMessage); msg should include(s.name); retry shouldBe SourceReadLimits.BusyRetryAfterSeconds }
          case other => fail(s"${s.name}: expected a 503 refusal, got $other")
        }
      }
      val took = (System.nanoTime() - t0) / 1e9
      took should be >= 9.0
      took should be < 14.0
      filler.close(); pool.inUse shouldBe 0L; pool.waiting shouldBe 0
    }

    "reach a client of a BOUND HTTP server as 503 + Retry-After + the curated body before Pekko's 20 s request timeout".startedWith(together) {
      val (pool, filler) = fullPool()
      val service = serviceOver(csv, pool)
      val route = path("sample") { get { ServiceResponse.run(service.sample(DataSourceId("csv"), user))(_ => StatusCodes.OK) } }
      val binding = Await.result(Http(system.toTyped.classicSystem).newServerAt("localhost", 0).bind(route), 10.seconds)
      try {
        val t0   = System.nanoTime()
        val resp = Await.result(Http(system.toTyped.classicSystem).singleRequest(HttpRequest(uri = s"http://localhost:${binding.localAddress.getPort}/sample")), 25.seconds)
        val took = (System.nanoTime() - t0) / 1e9
        resp.status shouldBe StatusCodes.ServiceUnavailable
        resp.headers.find(_.is("retry-after")).map(_.value) shouldBe Some(SourceReadLimits.BusyRetryAfterSeconds.toString)
        val body = Await.result(resp.entity.toStrict(5.seconds), 6.seconds).data.utf8String
        body should include(SourceReadLimits.SourceRowsBusyMessage)
        took should be >= 9.0
        took should be < 20.0
      } finally { Await.result(binding.unbind(), 5.seconds); filler.close() }
    }
  }
}
