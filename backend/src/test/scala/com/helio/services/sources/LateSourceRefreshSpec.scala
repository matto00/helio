package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceRequest, PatchDataSourceRequest, RestApiConfigPayload, SqlCreateSourceRequest, SqlSourceConfigPayload}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import com.helio.testsupport.{LateRead, PagingRunHarness, SqlTestTls, StoredColumns}
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._

import java.net.InetAddress
import java.time.Instant
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.concurrent.Future

/** HEL-2330: a read of a source that ends after its settings were edited stores nothing. The stub holds the old settings' reply until the
 *  edit is saved and its own read is stored, so the order is fixed, not timed. */
class LateSourceRefreshSpec extends AnyWordSpec with Matchers with Eventually with PagingRunHarness {

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(10, Seconds), Span(20, Millis))

  /** One held reply: the path's first request answers `body` once `release` opens (`arrived` opens when it reaches the stub); later ones
   *  answer `after` at once. */
  private final class Held(path: String, body: String, after: String = "") {
    val arrived = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    private val calls = new AtomicInteger(0)
    extraBodies.put(path, _ => if (calls.getAndIncrement() == 0) { arrived.countDown(); release.await(20, TimeUnit.SECONDS); body } else after)
    def started(): Unit = arrived.await(20, TimeUnit.SECONDS) shouldBe true
  }

  extraBodies.put("/first", _ => """[{"id":1}]""")
  extraBodies.put("/new", _ => """[{"new_column":1}]""")

  private val Changed = ServiceError.Conflict("This source changed while it was being read; try again")

  private lazy val auditRepo = new AuditEventRepository(new DbContext(db, db))
  private lazy val audited =
    new SourceService(dataSourceRepo, driver, auditService = new AuditService(auditRepo), connectorRepo = stubConnectorRepo)

  override def beforeAll(): Unit = {
    super.beforeAll()
    import PostgresProfile.api._
    val id = dummyUser.id.value
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"$id@hel2330.test"}, now()) ON CONFLICT DO NOTHING"""))
  }

  private def request(cfg: String) = PatchDataSourceRequest(None, Some(cfg.parseJson.asJsObject))
  private def edit(id: DataSourceId, cfg: String) = await(sourceService.configEdit.patch(id, request(cfg), dummyUser)).toOption.get
  private def columns(id: DataSourceId): Vector[String] = await(StoredColumns.of(dataSourceRepo, id)).map(_.name)
  private def endpointOf(id: DataSourceId): String = await(dataSourceRepo.findByIdInternal(id)).get.asInstanceOf[RestSource].config.endpoint
  private def refreshEvents(id: DataSourceId): Int =
    await(auditRepo.findByActor(dummyUser.id, dummyUser.id)).count(e => e.resourceId.contains(id.value) && e.action == "data_source.refresh")

  /** Another backend process: its own repository, pool and service over the same database. */
  private def onAnotherInstance[A](body: SourceService => A): A = {
    val otherDb = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(4))
    try body(new SourceService(new DataSourceRepository(new DbContext(otherDb, otherDb)), driver, connectorRepo = stubConnectorRepo))
    finally otherDb.close()
  }

  "a refresh that ends after an edit" should {
    "answer a conflict and leave the columns found for the new settings, with the edit made on another instance" in {
      val held    = new Held("/old", """[{"old_column":1}]""", after = """[{"old_column":1}]""")
      val (_, ds) = seedWith("/old", None, None, "")
      val late    = audited.refresh(ds, dummyUser)
      held.started()
      onAnotherInstance(other => await(other.configEdit.patch(ds, request("""{"endpoint":"/new"}"""), dummyUser)).toOption.get.fetchError shouldBe None)
      columns(ds) shouldBe Vector("new_column")
      held.release.countDown()
      await(late) shouldBe Left(Changed)
      columns(ds) shouldBe Vector("new_column")

      // The refresh that does succeed writes the one event: the refused one wrote none.
      await(audited.refresh(ds, dummyUser)).isRight shouldBe true
      eventually(refreshEvents(ds) shouldBe 1)
    }

    "store its columns when the source is edited and edited back meanwhile" in {
      val held    = new Held("/back", """[{"old_column":1}]""", after = """[{"edit_back_column":1}]""")
      val (_, ds) = seedWith("/back", None, None, "")
      val late    = sourceService.refresh(ds, dummyUser)
      held.started()
      edit(ds, """{"endpoint":"/new"}""").fetchError shouldBe None
      edit(ds, """{"endpoint":"/back"}""").fetchError shouldBe None
      columns(ds) shouldBe Vector("edit_back_column")
      held.release.countDown()
      await(late).isRight shouldBe true
      columns(ds) shouldBe Vector("old_column")
    }
  }

  "an edit whose own read ends after a second edit" should {
    "answer the second edit's settings and columns, with the text in fetchError" in {
      val held    = new Held("/slow-edit", """[{"first_edit_column":1}]""")
      val (_, ds) = seedWith("/first", None, None, "")
      val first   = sourceService.configEdit.patch(ds, request("""{"endpoint":"/slow-edit"}"""), dummyUser)
      held.started()
      edit(ds, """{"endpoint":"/new"}""").fetchError shouldBe None
      held.release.countDown()
      val answer = await(first).toOption.get
      answer.fetchError shouldBe Some(Changed.message)
      answer.inferredSchema shouldBe None
      val source = answer.source.toJson.asJsObject.fields
      source("config").asJsObject.fields("endpoint") shouldBe JsString("/new")
      source("inferredSchema").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("name")) shouldBe Vector(JsString("new_column"))
      columns(ds) shouldBe Vector("new_column")
    }
  }

  "a change of a setting that shapes no column, made during an edit's read" should {
    val changes = Seq[(String, DataSourceId => Unit)](
      "the row cap" -> (id => edit(id, """{"rowCap":50}""").fetchError shouldBe None),
      "the name"    -> (id => await(dataSourceRepo.rename(id, "renamed", Instant.now(), dummyUser)).isDefined shouldBe true)
    )
    changes.foreach { case (what, change) =>
      s"keep the columns the read found, for $what" in {
        val path    = s"/slow-${what.replace(' ', '-')}"
        val held    = new Held(path, """[{"first_edit_column":1}]""")
        val (_, ds) = seedWith("/first", None, None, "")
        val first   = sourceService.configEdit.patch(ds, request(s"""{"endpoint":"$path"}"""), dummyUser)
        held.started()
        change(ds)
        held.release.countDown()
        await(first).toOption.get.fetchError shouldBe None
        columns(ds) shouldBe Vector("first_edit_column")
        endpointOf(ds) shouldBe path
      }
    }
  }

  "a create whose source is edited during its first read" should {
    "leave the edit's columns and answer the source as it is now" in {
      val held    = new Held("/slow-create", """[{"created_column":1}]""")
      val payload = RestApiConfigPayload(connectorId = Some("c-plain"), endpoint = Some("/slow-create"))
      val create  = sourceService.createRest(CreateSourceRequest("late-create", DataSourceKind.RestApi, payload, None), dummyUser)
      held.started()
      val ds = await(dataSourceRepo.findAll(dummyUser.id, Page(0, 200), None)).items.find(_.name == "late-create").get.id
      edit(ds, """{"endpoint":"/new"}""").fetchError shouldBe None
      held.release.countDown()
      val answer = await(create).toOption.get
      answer.fetchError shouldBe Some(Changed.message)
      answer.inferredSchema shouldBe None
      answer.source.toJson.asJsObject.fields("config").asJsObject.fields("endpoint") shouldBe JsString("/new")
      columns(ds) shouldBe Vector("new_column")
    }
  }

  "a late refresh of a sql source" should {
    "store nothing when the query is edited while the database is read" in {
      val duringRead = new AtomicReference[() => Unit](() => ())
      val resolve    = (host: String) => { duringRead.get.apply(); ContentSourceSupport.defaultResolveHost(host) }
      val admitLocal = (host: String, addr: InetAddress) => host != "localhost" && ContentSourceSupport.isBlockedAddress(addr)
      val sql        = new SourceService(dataSourceRepo, driver, sqlResolveHost = resolve, sqlIsBlocked = admitLocal)
      val cfg = SqlTestTls.insecure(SqlSourceConfigPayload("postgresql", "localhost", embeddedPostgres.getPort, "postgres", "postgres", "postgres", "SELECT 1 AS one", None))
      val ds  = DataSourceId(await(sql.createSql(SqlCreateSourceRequest("late-sql", DataSourceKind.Sql, cfg), dummyUser)).toOption.get.source.id)

      LateRead.refusedAfterEdit(dataSourceRepo, ds, dummyUser) {
        case s: SqlSource => s.copy(config = s.config.copy(query = "SELECT 2 AS two"))
        case other        => other
      }(edit => duringRead.set(edit))(sql.refresh(ds, dummyUser))
    }
  }
}
