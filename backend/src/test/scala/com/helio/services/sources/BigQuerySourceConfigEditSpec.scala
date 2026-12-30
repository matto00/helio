package com.helio.services.sources

import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, CreatePipelineStepRequest}
import com.helio.api.protocols.sources.{BigQueryCreateSourceRequest, BigQuerySourceConfigPayload, CreateSourceResponse, DataSourceProtocol, PatchDataSourceRequest}
import com.helio.domain.connectors.{BigQueryConnectorDriver, BigQueryStub, PrincipalSlots, SchemaSiblings, SchemaUnit, ServiceAccountKey, WeightedReadPool}
import com.helio.domain.engine.{InProcessPipelineEngine, SourceReadLimits}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository, PipelineRootRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.pipelines.PipelineService
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{FeatureFlagTestSupport, StoredColumns, UserSeeding}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.flywaydb.core.Flyway
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json._

import java.net.InetAddress
import java.nio.file.Paths
import java.security.SecureRandom
import java.util.{Base64, UUID}
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Success

/** HEL-2321: the owner's config edit of a saved BigQuery source through the real service and an embedded Postgres, the API answered by the stub,
 *  which records every request: an edit may send a dry run or `tables.get`, never a query. */
class BigQuerySourceConfigEditSpec extends AnyWordSpec with Matchers with BigQueryStub with DataSourceProtocol {

  private var pg: EmbeddedPostgres             = _
  private var db: JdbcBackend.Database         = _
  private var sources: DataSourceRepository    = _
  private var service: SourceService           = _
  private var driver: BigQueryConnectorDriver  = _

  private val owner = UserId(UUID.randomUUID().toString)
  private val user  = AuthenticatedUser(owner)

  override def beforeAll(): Unit = {
    super.beforeAll()
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    val ctx   = new DbContext(db, db)
    val bytes = new Array[Byte](32); new SecureRandom().nextBytes(bytes)
    val backend = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel2321-test")))
    val creds   = new ConnectorCredentialRepository(ctx, backend)
    sources = new DataSourceRepository(ctx)
    driver = new BigQueryConnectorDriver(creds, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, ownerGate = flagOn)(bqSystem) {
      override protected def apiBase: String = apiBaseUrl
      override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
    }
    service = new SourceService(sources, null, bigQuery = driver, featureGate = FeatureFlagTestSupport.bigQueryOnGate)
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  private def await[A](f: Future[A]): A = Await.result(f, 30.seconds)
  private def unit(): SchemaUnit = new SchemaUnit(new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes), "u1", new PrincipalSlots(4), new SchemaSiblings)

  // ---- what the stub holds: the columns BigQuery reports, the rows, and how it answers a dry run ----

  private val Query    = "SELECT name FROM ds.t"
  private val NewQuery = "SELECT name, n FROM ds.t"

  private def schema(columns: Seq[String]): String = schemaOf(columns.map(field(_, "STRING")): _*)
  private def rows(columns: Seq[String], count: Int): String = rowsOf((1 to count).map(i => rowOf(columns.map(c => Some(s"$c$i")): _*)): _*)

  private def dryRunReply(columns: Seq[String]): HttpResponse =
    jsonOk(s"""{"jobComplete":true,"statementType":"SELECT","totalBytesProcessed":"10","schema":${schema(columns)}}""")

  /** A query source answers `columns` and `count` rows; a table source answers the same through `tables.get` and `tabledata.list`. */
  private def serve(columns: Seq[String] = Seq("name"), count: Int = 3, numRows: Int = 3, onDryRun: Option[HttpResponse] = None): Unit = {
    seen.clear()
    script = s =>
      if (s.isDryRun) onDryRun.getOrElse(dryRunReply(columns))
      else if (s.method == "POST") jsonOk(s"""{"jobComplete":true,"jobReference":{"jobId":"j1"},"schema":${schema(columns)},"rows":${rows(columns, count)},"totalRows":"$count"}""")
      else if (s.path.endsWith("/data")) jsonOk(s"""{"rows":${rows(columns, count)},"totalRows":"$count"}""")
      else jsonOk(s"""{"type":"TABLE","numRows":"$numRows","schema":${schema(columns)}}""")
  }

  private def create(name: String, query: Option[String] = Some(Query), table: Option[String] = None, rowCap: Option[Int] = None): DataSourceId = {
    serve()
    val payload = BigQuerySourceConfigPayload("my-project", dataset = table.map(_ => "ds"), table = table, query = query.filter(_ => table.isEmpty),
      rowCap = rowCap.map(JsNumber(_)), serviceAccountKey = Some(validKeyJson))
    val created = await(service.createBigQuery(BigQueryCreateSourceRequest(name, "bigquery", payload), user)).toOption.get
    created.fetchError shouldBe None
    DataSourceId(created.source.id)
  }

  private def patch(id: DataSourceId, config: (String, JsValue)*): Either[ServiceError, CreateSourceResponse] =
    await(service.configEdit.patch(id, PatchDataSourceRequest(None, Some(JsObject(config: _*))), user, unit()))

  private def edited(id: DataSourceId, config: (String, JsValue)*): CreateSourceResponse =
    patch(id, config: _*).fold(err => fail(s"edit refused: ${err.message}"), identity)

  private def stored(id: DataSourceId): BigQuerySource = await(sources.findByIdInternal(id)).get.asInstanceOf[BigQuerySource]
  private def columns(id: DataSourceId): Seq[String]   = await(StoredColumns.of(sources, id)).map(_.name)
  private def inferred(r: CreateSourceResponse): Seq[String] = r.inferredSchema.get.fields.map(_.name)

  private def engine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), bigQuery = driver)(ExecutionContext.global)
  private def runRows(id: DataSourceId) = await(engine.loadRowsWithStats(stored(id), sources))._1

  private def sentQueries(requests: List[Seen]): List[String] = requests.map(_.json.fields("query").asInstanceOf[JsString].value)

  "an edit of a BigQuery query" should {
    "find the new columns by a dry run alone, keeping the project and the key" in {
      val id     = create("gains-a-column")
      val before = stored(id).config
      serve(Seq("name", "n"))
      val after = edited(id, "query" -> JsString(NewQuery))
      after.fetchError shouldBe None
      inferred(after) shouldBe Seq("name", "n")
      columns(id) shouldBe Seq("name", "n")
      seenList.map(_.isDryRun) shouldBe List(true)
      sentQueries(seenList) shouldBe List(NewQuery)
      stored(id).config shouldBe before.copy(query = Some(NewQuery))
    }

    "describe the source again when the named query is the stored one" in {
      val id = create("restated")
      serve(Seq("name", "n"))
      inferred(edited(id, "query" -> JsString(Query))) shouldBe Seq("name", "n")
      seenList.map(_.isDryRun) shouldBe List(true)
    }

    "run the new query under the 1 GiB cap, with the columns the edit reported" in {
      val id = create("run-after")
      serve(Seq("name", "n"))
      edited(id, "query" -> JsString(NewQuery))
      serve(Seq("name", "n"))
      runRows(id).flatMap(_.keySet).toSet shouldBe Set("name", "n")
      sentQueries(realQueries) shouldBe List(NewQuery)
      realQueries.head.json.fields("maximumBytesBilled") shouldBe JsString("1073741824")
    }

    val failures: Seq[(String, () => HttpResponse, String)] = Seq(
      ("BigQuery refuses the query", () => jsonStatus(400, """{"error":{"message":"Unrecognized name: nope"}}"""), "Unrecognized name"),
      ("the dry run reports another statement type", () => dryRun(Some("DELETE"), 10), BigQueryConnectorDriver.NotSelectMessage),
      ("the dry run estimates more than 1 GiB", () => dryRun(Some("SELECT"), 2L * BigQueryConnectorDriver.BillingCapBytes), "over the 1 GiB limit"),
      ("the dry run holds no columns", () => dryRun(Some("SELECT"), 10),
        "saving again does not help. \"Re-read columns\" in the source's settings, or a refresh over the API, runs the query, which is billed")
    )

    failures.foreach { case (name, reply, text) =>
      s"stay saved with the old columns and say why when $name, then take them from the same query saved again" in {
        val id = create(s"failed-$name")
        serve(onDryRun = Some(reply()))
        val after = edited(id, "query" -> JsString(NewQuery))
        after.fetchError.get.toLowerCase should include(text.toLowerCase)
        after.inferredSchema shouldBe None
        stored(id).config.query shouldBe Some(NewQuery)
        columns(id) shouldBe Seq("name")
        realQueries shouldBe empty
        serve(Seq("name", "n"))
        inferred(edited(id, "query" -> JsString(NewQuery))) shouldBe Seq("name", "n")
        seenList.map(_.isDryRun) shouldBe List(true)
      }
    }

    "refuse a query that writes, with create's message, sending and writing nothing" in {
      val id     = create("writes")
      val before = stored(id).config
      for (query <- Seq("DELETE FROM ds.t WHERE true", "SELECT 1; DELETE FROM ds.t WHERE true", "CALL ds.p()", "UPDATE ds.t SET n = 1 WHERE true")) {
        serve()
        withClue(query) {
          val refusal = patch(id, "query" -> JsString(query)).left.toOption.get
          refusal shouldBe a[ServiceError.BadRequest]
          refusal.message should startWith("BigQuery sources are read-only: ")
          seenList shouldBe empty
        }
      }
      stored(id).config shouldBe before
    }

    "refuse a blank or null query by name" in {
      val id = create("blank")
      serve()
      patch(id, "query" -> JsString("  ")).left.toOption shouldBe Some(ServiceError.BadRequest("query is required"))
      patch(id, "query" -> JsNull).left.toOption shouldBe Some(ServiceError.BadRequest("query must not be null"))
      seenList shouldBe empty
      stored(id).config.query shouldBe Some(Query)
    }
  }

  "a row cap edit of a BigQuery source" should {
    "send nothing, keep the columns, and cap the next run; null clears it" in {
      val id = create("cap")
      serve()
      val after = edited(id, "rowCap" -> JsNumber(2))
      seenList shouldBe empty
      after.inferredSchema shouldBe None
      after.fetchError shouldBe None
      after.source.inferredSchema.map(_.name) shouldBe Vector("name")
      stored(id).config.rowCap shouldBe Some(2)
      runRows(id) should have size 2
      serve()
      edited(id, "rowCap" -> JsNull)
      stored(id).config.rowCap shouldBe None
      runRows(id) should have size 3
    }

    "be refused outside its range, writing and sending nothing" in {
      val id = create("bad-cap")
      serve()
      patch(id, "rowCap" -> JsNumber(25001)).left.toOption.get.message should include("rowCap")
      seenList shouldBe empty
      stored(id).config.rowCap shouldBe None
    }
  }

  "an edit of a BigQuery table source" should {
    "describe the new table by tables.get alone, with the row-cap notice, and run from it" in {
      val id = create("table", table = Some("t"), rowCap = Some(2))
      serve(Seq("name", "n"), numRows = 5000)
      val after = edited(id, "table" -> JsString("t2"))
      after.fetchError shouldBe None
      inferred(after) shouldBe Seq("name", "n")
      after.rowCapNotice.get should include("5000 rows")
      seenList.map(s => s.method -> s.path) shouldBe List("GET" -> "projects/my-project/datasets/ds/tables/t2")
      stored(id).config.table shouldBe Some("t2")
      stored(id).config.dataset shouldBe Some("ds")
      serve(Seq("name", "n"))
      runRows(id).flatMap(_.keySet).toSet shouldBe Set("name", "n")
      seenList.map(_.path).distinct should contain("projects/my-project/datasets/ds/tables/t2/data")
    }

    "stay saved with the old columns when BigQuery does not know the table, and for a blank name be refused" in {
      val id = create("table-missing", table = Some("t"))
      seen.clear()
      script = _ => jsonStatus(404, """{"error":{"message":"Not found: Table my-project:ds.gone"}}""")
      edited(id, "table" -> JsString("gone")).fetchError.get should include("Not found")
      columns(id) shouldBe Seq("name")
      patch(id, "table" -> JsString("  ")).left.toOption shouldBe Some(ServiceError.BadRequest("table is required"))
      stored(id).config.table shouldBe Some("gone")
    }

    "tell the user to choose another table when this one's description holds no columns" in {
      val id = create("table-bare", table = Some("t"))
      seen.clear()
      script = _ => jsonOk("""{"type":"TABLE","numRows":"0"}""")
      edited(id, "table" -> JsString("bare")).fetchError shouldBe Some(
        "BigQuery did not return the columns. The edit is saved and the old columns stay; the table has none to give, so choose another table")
      columns(id) shouldBe Seq("name")
    }
  }

  "a step that uses a column the edited query no longer selects" should {
    "stay in the pipeline and be named by analyze" in {
      val ctx      = new DbContext(db, db)
      val steps    = new PipelineStepRepository(ctx)
      val pipeline = new PipelineService(
        new PipelineRepository(ctx, sources), steps, sources, outputRepo = new OutputRepository(ctx), pipelineRootRepo = new PipelineRootRepository(ctx))
      val id = create("vanishing")
      val pid = PipelineId(await(pipeline.create(CreatePipelineRequest(name = "p", roots = Vector(CreatePipelineRootRequest(sourceId = Some(id.value)))), user))
        .fold(e => fail(e.message), identity).id)
      val select = CreatePipelineStepRequest(`type` = "select", config = JsObject("fields" -> JsArray(JsString("name"))))
      await(pipeline.addStep(pid, select, user)) shouldBe a[Right[_, _]]
      serve(Seq("total"))
      edited(id, "query" -> JsString("SELECT total FROM ds.t")).fetchError shouldBe None
      await(steps.listByPipeline(pid, user)) should have size 1
      val analyzed = await(pipeline.analyze(pid, user, unit())).fold(e => fail(e.message), identity)
      analyzed.warnings.map(w => w.code -> w.message) shouldBe Vector(
        "field-not-in-input-schema" -> "select: field 'name' not found in this step's inferred input schema (available: total)")
    }
  }
}
