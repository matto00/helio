package com.helio.api.routes.pipelines

import com.helio.testsupport.{SqlTestTls, UserSeeding}
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.api.routes.pipelines.PipelineRoutes
import com.helio.services.sources.{ContentSourceSupport, SourceService}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.JsonProtocols
import com.helio.api.protocols.pipelines.PipelineProposalSource
import com.helio.api.protocols.sources.SqlSourceConfigPayload
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.pipelines.PipelineService
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.JsonSchemaValidation
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

/** HEL-1977: shared lifecycle, fixtures and helpers of [[PipelineAnalyzeProposalRoutesSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait PipelineAnalyzeProposalRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def routeEc                                    = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres       = _
  protected var db: JdbcBackend.Database                 = _
  protected var pipelineRepo: PipelineRepository         = _
  protected var pipelineStepRepo: PipelineStepRepository = _
  protected var dataSourceRepo: DataSourceRepository     = _

  protected val dummyUser = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))
  protected var outputRepo: OutputRepository = _


  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db               = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx          = new DbContext(db, db)(routeEc)
    outputRepo = new OutputRepository(ctx)
    dataSourceRepo   = new DataSourceRepository(ctx)(routeEc)
    pipelineRepo     = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    pipelineStepRepo = new PipelineStepRepository(ctx)(routeEc)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  // DB helpers

  protected def cleanAll(): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"DELETE FROM pipeline_steps"))
    await(db.run(sqlu"DELETE FROM pipelines"))
    await(db.run(sqlu"DELETE FROM data_sources"))
  }

  protected def dataSourceCount(): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT COUNT(*) FROM data_sources".as[Int])).head
  }
  protected def pipelineCount(): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT COUNT(*) FROM pipelines".as[Int])).head
  }
  protected def pipelineStepCount(): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT COUNT(*) FROM pipeline_steps".as[Int])).head
  }

  /** Projects a `DataField`-shaped JSON array (`{name,displayName,dataType,nullable}`, this
   *  spec's existing literal shape) into the `SchemaField`-shaped array (`{name,type}`)
   *  `data_sources.inferred_schema` actually stores (HEL-904). */
  protected def toSchemaFieldsJson(dataFieldsJson: String): String =
    dataFieldsJson.parseJson match {
      case JsArray(items) =>
        JsArray(items.map { item =>
          val obj = item.asJsObject
          JsObject("name" -> obj.fields("name"), "type" -> obj.fields("dataType"))
        }).compactPrint
      case other => other.compactPrint
    }

  /** Seeds a caller-owned DataSource with its own `inferred_schema` populated directly
   *  (HEL-904 — there is no companion DataType anymore). Returns the DataSource id. */
  protected def seedDataSource(ownerId: String, name: String, fields: String): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val schemaFieldsJson = toSchemaFieldsJson(fields)
    await(db.run(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, inferred_schema, created_at, updated_at)
             VALUES ($dsId, $name, 'rest_api', '{}', $ownerId::uuid, $schemaFieldsJson::jsonb, now(), now())"""
    ))
    dsId
  }

  // Route wiring

  /** A `RestApiConnectorDriver` that never actually reaches the network — the
   *  static/sql-only tests below never exercise it; the "no connector call"
   *  assertion (3.3) swaps in `countingConnector` instead. */
  protected def noNetworkConnector: RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP in tests"))))

  protected def countingConnector(counter: AtomicInteger): RestApiConnectorDriver =
    new RestApiConnectorDriver(Some { _ =>
      counter.incrementAndGet()
      Future.successful(Left("should not be called"))
    })

  protected def routesWith(connector: RestApiConnectorDriver): Route = {
    implicit val ec: ExecutionContext = routeEc
    // HEL-952 task 8.1b: `resolveInlineSourceSchema`'s sql branch reuses `sourceService`'s
    // sqlResolveHost/sqlIsBlocked (design.md Decision 4a) — admits this spec's known-safe
    // "localhost" host past the egress guard (real, unmodified isBlockedAddress for every other
    // host), repairing the inline-sql-source analyze coverage below.
    val admitLocalhost: (String, InetAddress) => Boolean =
      (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
    val sourceService = new SourceService(
      dataSourceRepo, connector, sqlIsBlocked = admitLocalhost
    )
    val service = new PipelineService(pipelineRepo, pipelineStepRepo, dataSourceRepo, connector, sourceService = sourceService, outputRepo = outputRepo)
    new PipelineRoutes(service, dummyUser).routes
  }

  protected def routes: Route = routesWith(noNetworkConnector)

  /** A SQL config that queries the embedded Postgres instance itself — same
   *  pattern `SourceServiceSupport.sqlConfig`/`SqlConnectorSpec.liveConfig` use. */
  protected def sqlConfigPayload(query: String, port: Int = embeddedPostgres.getPort): SqlSourceConfigPayload =
    SqlTestTls.insecure(SqlSourceConfigPayload(
      dialect  = "postgresql",
      host     = "localhost",
      port     = port,
      database = "postgres",
      user     = "postgres",
      password = "postgres",
      query    = query
    ))

  protected val noInlineSource = PipelineProposalSource(
    sourceId = None, `type` = None, name = None,
    csvConfig = None, restConfig = None, sqlConfig = None, staticConfig = None
  )

  // Tests
}
