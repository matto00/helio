package com.helio.domain.connectors

import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.model._
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import com.helio.testsupport.SqlTestTls
import com.helio.services.sources.ContentSourceSupport
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.unmarshalling.Unmarshal
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.nio.file.Paths
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** The sync marker is a seam for incremental sync: the REST and SQL run-path reads accept one and ignore it, so a read with a marker sends the same
 *  request / runs the same query and returns the same rows as a read without one. */
class SyncMarkerRunPathSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private final case class Seen(method: String, uri: String, headers: Vector[(String, String)], body: String)
  private val requests = new ConcurrentLinkedQueue[Seen]()
  private var binding: Http.ServerBinding = _
  private var restPort: Int               = _
  private var pg: EmbeddedPostgres        = _

  override def beforeAll(): Unit = {
    binding = Await.result(
      Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind { req =>
        Unmarshal(req.entity).to[String].map { body =>
          // Date and Timeout-Access vary per request by themselves; every header the driver chose to send is compared.
          val hs = req.headers.filterNot(h => Set("timeout-access", "date").contains(h.lowercaseName)).map(h => h.lowercaseName -> h.value).toVector
          requests.add(Seen(req.method.value, req.uri.toString, hs, body))
          HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, """[{"id":1},{"id":2},{"id":3}]"""))
        }(ExecutionContext.global)
      },
      10.seconds
    )
    restPort = binding.localAddress.getPort
    pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
  }
  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    pg.close()
    super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  private val connector = Connector(
    ConnectorId("c-sync"), UserId("u-sync"), "stub", DataSourceKind.RestApi, "http://localhost", "{}",
    Some(ConnectorCredentialId("cred")), Instant.EPOCH, Instant.EPOCH
  )
  private lazy val repo: ConnectorRepository = new ConnectorRepository(null, null) {
    override def findByIdInternal(id: ConnectorId): Future[Option[Connector]] =
      Future.successful(Some(connector.copy(baseUrl = s"http://localhost:$restPort")))
  }

  "The REST run path (fetchInUnit)" should {

    "send the identical request and return the same rows with and without a sync marker" in {
      val driver = new RestApiConnectorDriver(connectorRepoOpt = Some(repo), isBlocked = (_, _) => false)
      val cfg    = RestApiConfig(connectorId = "c-sync", endpoint = "/items?a=1")
      def run(marker: Option[SyncMarker]) = {
        requests.clear()
        val out = await(driver.fetchInUnit(cfg, 10, ConnectorResolveContext.Internal, null, marker))
        (out, requests.asScala.toVector)
      }
      val (plainOut, plainReqs) = run(None)
      val (sinceOut, sinceReqs) = run(Some(SyncMarker.Since(Instant.parse("2026-01-01T00:00:00Z"))))
      val (curOut, curReqs)     = run(Some(SyncMarker.Cursor("abc")))
      plainReqs should have size 1
      plainOut.map(_.rows.size) shouldBe Right(3)
      sinceReqs shouldBe plainReqs
      curReqs shouldBe plainReqs
      sinceOut shouldBe plainOut
      curOut shouldBe plainOut
    }
  }

  "The SQL run path (fetchPooled)" should {

    val admitLocalhost: (String, InetAddress) => Boolean =
      (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

    def source(q: String) = {
      val cfg = SqlTestTls.insecure(SqlSourceConfig("postgresql", "localhost", pg.getPort, "postgres", "postgres", "postgres", q))
      SqlSource(DataSourceId("s-sync"), "orders", UserId("u"), Instant.now(), Instant.now(), cfg)
    }

    "run the identical query and return the same rows with and without a sync marker" in {
      val src      = source("select g as id from generate_series(1, 5) g order by g")
      val registry = new SqlPoolRegistry()
      def run(marker: Option[SyncMarker]) =
        await(SqlConnectorDriver.fetchPooled(src, 10, isBlocked = admitLocalhost, registry = registry, syncMarker = marker))
      val plain = run(None)
      plain.map(_.rows.size) shouldBe Right(5)
      run(Some(SyncMarker.Cursor("abc"))) shouldBe plain
      run(Some(SyncMarker.Since(Instant.parse("2026-01-01T00:00:00Z")))) shouldBe plain
    }
  }

  "The engine load" should {

    "pass no sync marker to the REST read" in {
      val seen = new ConcurrentLinkedQueue[Option[SyncMarker]]()
      val recording = new RestApiConnectorDriver(connectorRepoOpt = Some(repo), isBlocked = (_, _) => false) {
        override def fetchInUnit(config: RestApiConfig, maxRows: Int, resolveContext: ConnectorResolveContext, rows: RowsHold, syncMarker: Option[SyncMarker])(
            implicit ec: ExecutionContext
        ): Future[Either[String, FetchOutcome]] = {
          seen.add(syncMarker)
          super.fetchInUnit(config, maxRows, resolveContext, rows, syncMarker)
        }
      }
      val engine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), recording)
      val ds = RestSource(DataSourceId("ds-sync"), "rest", UserId("u-sync"), Instant.now(), Instant.now(), RestApiConfig(connectorId = "c-sync", endpoint = "/items"))
      await(engine.loadRows(ds, null))
      seen.asScala.toVector shouldBe Vector(None)
    }
  }
}
