package com.helio.api.routes.pipelines

import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.api.routes.pipelines.PipelineRoutes
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.JsonProtocols
import com.helio.api.protocols.pipelines.PipelineAnalyzeConciseResponse
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.pipelines.PipelineService
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.JsonSchemaValidation
import spray.json._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._
import java.util.UUID
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt
import com.helio.domain.steps.SecondaryInput

/** HEL-1977: shared lifecycle, fixtures and helpers of [[PipelineAnalyzeRoutesSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait PipelineAnalyzeRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def routeEc                                    = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres    = _
  protected var db: JdbcBackend.Database              = _
  protected var pipelineRepo: PipelineRepository      = _
  protected var pipelineStepRepo: PipelineStepRepository = _
  protected var dataSourceRepo: DataSourceRepository  = _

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

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  // DB helpers

  protected def cleanPipelines(): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"DELETE FROM pipeline_steps"))
    await(db.run(sqlu"DELETE FROM pipelines"))
  }

  /** Projects a `DataField`-shaped JSON array (`{name,displayName,dataType,nullable}`, this
   *  spec's existing literal shape) into the `SchemaField`-shaped array (`{name,type}`)
   *  `data_sources.inferred_schema` actually stores (HEL-904) — kept as a translation layer
   *  here rather than rewriting every `sourceFields` literal below. */
  protected def toSchemaFieldsJson(dataFieldsJson: String): String =
    dataFieldsJson.parseJson match {
      case JsArray(items) =>
        JsArray(items.map { item =>
          val obj = item.asJsObject
          JsObject("name" -> obj.fields("name"), "type" -> obj.fields("dataType"))
        }).compactPrint
      case other => other.compactPrint
    }

  /** Seeds a DataSource (its own `inferred_schema` populated directly, HEL-904 — there is no
   *  companion DataType anymore) + a Pipeline. Returns (pipelineId, dataSourceId). `fields` is
   *  the legacy `DataField`-shaped JSON this spec's literals already use; translated to
   *  `SchemaField` shape before being written to `inferred_schema`. */
  protected def seedPipelineWithSchema(fields: String): (String, String) = {
    import PostgresProfile.api._
    val dsId  = UUID.randomUUID().toString
    val outId = UUID.randomUUID().toString   // output DataType
    val pid   = UUID.randomUUID().toString
    val ownerId = dummyUser.id.value
    val schemaFieldsJson = toSchemaFieldsJson(fields)

    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, inferred_schema, created_at, updated_at)
             VALUES ($dsId, 'test-ds', 'rest_api', '{}', $ownerId::uuid, $schemaFieldsJson::jsonb, now(), now())""",
      
      sqlu"""INSERT INTO pipelines (id, name, created_at, updated_at) VALUES ($pid, 'test-pipeline', now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    )))
    (pid, dsId)
  }

  protected def routes: Route = {
    implicit val ec: ExecutionContext = routeEc
    val service = new PipelineService(pipelineRepo, pipelineStepRepo, dataSourceRepo, outputRepo = outputRepo)
    new PipelineRoutes(service, dummyUser).routes
  }
}
