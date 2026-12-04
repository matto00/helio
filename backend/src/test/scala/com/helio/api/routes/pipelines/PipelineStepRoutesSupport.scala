package com.helio.api.routes.pipelines

import com.helio.testsupport.UserSeeding
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.api._
import com.helio.api.routes.pipelines.PipelineStepRoutes
import com.helio.services.pipelines.PipelineService
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile
import spray.json._
import java.util.UUID
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt
import com.helio.domain.steps.SecondaryInput
import com.helio.testkit.HelioRouteTest

/** HEL-1977: shared lifecycle, fixtures and helpers of [[PipelineStepRoutesSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait PipelineStepRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var stepRepo: PipelineStepRepository   = _
  protected var pipelineRepo: PipelineRepository   = _
  protected var dataSourceRepo: DataSourceRepository = _
  protected var outputRepo: OutputRepository = _


  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, viewerUser.id) // HEL-1347: the cross-user source's owner_id is a real FK to users
    val ctx        = new DbContext(db, db)(typedSystem.executionContext)
    outputRepo = new OutputRepository(ctx)
    dataSourceRepo = new DataSourceRepository(ctx)(typedSystem.executionContext)
    stepRepo     = new PipelineStepRepository(ctx)(typedSystem.executionContext)
    pipelineRepo = new PipelineRepository(ctx, dataSourceRepo)(typedSystem.executionContext)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  protected def cleanSteps(): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"DELETE FROM pipeline_steps"))
  }

  protected def seedPipeline(): String = {
    import PostgresProfile.api._
    val pid  = UUID.randomUUID().toString
    val dsId = UUID.randomUUID().toString
    val dtId = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at) VALUES ($dsId, 'ds', 'rest_api', '{}', '00000000-0000-0000-0000-000000000001', now(), now())""",

      sqlu"""INSERT INTO pipelines (id, name, created_at, updated_at) VALUES ($pid, 'p', now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    )))
    pid
  }

  // HEL-913 task 7.3b: appends a second root to an already-seeded pipeline (`seedPipeline`
  // always creates exactly root 0). Raw SQL against the shared superuser connection, matching
  // this file's existing fixture convention.
  protected def addSecondRoot(pipelineId: String): String = {
    import PostgresProfile.api._
    val rootId = UUID.randomUUID().toString
    val dsId   = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at) VALUES ($dsId, 'ds2', 'rest_api', '{}', '00000000-0000-0000-0000-000000000001', now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($rootId, $pipelineId, $dsId, 1)"""
    )))
    rootId
  }

  // HEL-904 cycle-9: `addStep` with no `position` now extends the trunk
  // (splices as the current trunk-last step's sole child) rather than
  // creating a flat root sibling, so fixtures that need genuine flat ROOT
  // siblings (to test sibling-scoped splice/reorder behavior, which the
  // fixed `addStep` path no longer produces) seed directly via SQL, same
  // idiom as the pre-existing sibling-group reorder test below.
  protected def seedRootStep(pid: String, op: String, configJson: String, position: Int): String = {
    import PostgresProfile.api._
    val id = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
             VALUES ($id, $pid, $position, $op, $configJson::text, true, now(), now(), NULL, $pid)"""
    ))
    id
  }

  // HEL-973: like `seedRootStep`, but for a NON-default root -- `seedRootStep` hardcodes
  // `root_id = pipeline_id`, which only holds for `seedPipeline`'s own root 0.
  protected def seedRootStepForRoot(pid: String, rootId: String, op: String, configJson: String, position: Int): String = {
    import PostgresProfile.api._
    val id = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
             VALUES ($id, $pid, $position, $op, $configJson::text, true, now(), now(), NULL, $rootId)"""
    ))
    id
  }

  protected val dummyUser = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))
  protected val viewerUser = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000002"))

  protected def routes: Route = routesFor(dummyUser)

  protected def routesFor(user: AuthenticatedUser): Route = {
    implicit val ec: ExecutionContext = typedSystem.executionContext
    val service = new PipelineService(pipelineRepo, stepRepo, dataSourceRepo, outputRepo = outputRepo)
    new PipelineStepRoutes(service, user).routes
  }

  // -- HEL-407 fixture: grant `viewerUser` a viewer-only role on `pipelineId` --
  protected def grantViewer(pipelineId: String): Unit = {
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at)
             VALUES (${viewerUser.id.value}::uuid, 'viewer@test.local', now())
             ON CONFLICT DO NOTHING""",
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
             VALUES ('pipeline', $pipelineId, ${viewerUser.id.value}::uuid, 'viewer', now())"""
    )))
  }

  // ── Request body helpers (CS2c-3a discriminated-union shape) ─────────────
  protected def renameReq(): JsObject = JsObject("type" -> JsString("rename"), "config" -> JsObject("renames" -> JsObject()))
  protected def filterReq(): JsObject = JsObject(
    "type" -> JsString("filter"),
    "config" -> JsObject("combinator" -> JsString("AND"), "conditions" -> JsArray())
  )
  protected def castReq(): JsObject = JsObject("type" -> JsString("cast"), "config" -> JsObject("casts" -> JsObject()))
  protected def selectReq(fields: Vector[String] = Vector.empty): JsObject =
    JsObject("type" -> JsString("select"), "config" -> JsObject("fields" -> JsArray(fields.map(JsString(_)))))
  protected def joinReq(rightDsId: String): JsObject = JsObject(
    "type" -> JsString("join"),
    "config" -> JsObject(
      "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(rightDsId)),
      "joinKey"           -> JsString("id"),
      "joinType"          -> JsString("inner")
    )
  )
  protected def unionReq(otherDsId: String): JsObject = JsObject(
    "type" -> JsString("union"),
    "config" -> JsObject(
      "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(otherDsId)),
      "mode"              -> JsString("byPosition")
    )
  )
  protected def lookupReq(referenceDsId: String): JsObject = JsObject(
    "type" -> JsString("lookup"),
    "config" -> JsObject(
      "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(referenceDsId)),
      "sourceKey"             -> JsString("code"),
      "lookupKey"             -> JsString("code"),
      "columns"               -> JsArray(JsString("label"))
    )
  )
  protected def computeReq(column: String, expression: String): JsObject = JsObject(
    "type"   -> JsString("compute"),
    "config" -> JsObject("column" -> JsString(column), "expression" -> JsString(expression))
  )
  // HEL-410: merge an optional `position` list-index into a request body built by
  // one of the *Req() helpers above.
  protected def reqWithPosition(base: JsObject, position: Int): JsObject =
    JsObject(base.fields + ("position" -> JsNumber(position)))

  // HEL-412: merge an optional `enabled` flag into a request body built by one
  // of the *Req() helpers above.
  protected def reqWithEnabled(base: JsObject, enabled: Boolean): JsObject =
    JsObject(base.fields + ("enabled" -> JsBoolean(enabled)))

  // HEL-906 cycle 7 (task 3.2): merge an explicit `parentStepId` into a request body built
  // by one of the *Req() helpers above.
  protected def reqWithParentStepId(base: JsObject, parentStepId: String): JsObject =
    JsObject(base.fields + ("parentStepId" -> JsString(parentStepId)))

  // Evaluation-1 cycle-2 CR1: merge `attachAsTail: true` alongside an explicit `parentStepId`.
  protected def reqWithParentStepIdAsTail(base: JsObject, parentStepId: String): JsObject =
    JsObject(base.fields + ("parentStepId" -> JsString(parentStepId)) + ("attachAsTail" -> JsBoolean(true)))

  // Exact request body the "+ Add transformation step" picker sends on lookup-step
  // creation — frontend/src/features/pipelines/state/stepNarrowing.ts's
  // defaultConfigFor("lookup"). HEL-386 change request 2 regression coverage.
  protected def lookupDefaultReq(): JsObject = JsObject(
    "type" -> JsString("lookup"),
    "config" -> JsObject(
      "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString("")),
      "sourceKey"             -> JsString(""),
      "lookupKey"             -> JsString(""),
      "columns"               -> JsArray()
    )
  )

  // HEL-950: `defaultConfigFor("join")` seed shape (the palette seeds this shape on
  // "Join tables" since HEL-958, and agent/MCP and patch-set callers reach the
  // addStep/updateStep path with it too).
  protected def joinDefaultReq(): JsObject = JsObject(
    "type" -> JsString("join"),
    "config" -> JsObject(
      "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString("")),
      "joinKey"           -> JsString(""),
      "joinType"          -> JsString("inner")
    )
  )

  // Exact request body the "+ Add transformation step" picker sends on union-step
  // creation — frontend/src/features/pipelines/state/stepNarrowing.ts's
  // defaultConfigFor("union") ({ secondaryInput: {kind:"source",dataSourceId:""}, mode: "byPosition" }).
  // HEL-620 regression coverage.
  protected def unionDefaultReq(): JsObject = JsObject(
    "type" -> JsString("union"),
    "config" -> JsObject(
      "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString("")),
      "mode"              -> JsString("byPosition")
    )
  )

  // -- HEL-278 fixtures: seed a data source owned by ownerId, return its id --
  protected def seedDataSource(ownerId: String): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES (${dsId}, 'join-right', 'rest_api', '{}', ${ownerId}::uuid, now(), now())"""
    ))
    dsId
  }
}
