package com.helio.services.sources

import com.helio.testsupport.{StoredColumns, UserSeeding}
import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport

import com.helio.services.sources.DataSourceService
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import com.helio.api.protocols.sources.{StaticColumnPayload, StaticDataSourceRequest}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.LocalFileSystem
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json.{JsBoolean, JsNumber, JsString, JsValue}

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.UUID
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** Regression tests for HEL-261: inferred `DataType` schemas must derive
 *  field names and types exclusively from the source data — no fabricated
 *  or placeholder fields injected.
 *
 *  One test per source kind (CSV, Static). SQL coverage lives in
 *  `SqlConnectorSpec` because `SqlConnectorDriver.inferSchema` is a pure
 *  function requiring no DB. */
class SchemaInferenceRegressionSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with BeforeAndAfterAll with TempDirectorySupport {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private implicit val mat: Materializer                 = SystemMaterializer(typedSystem).materializer

  private var embeddedPostgres: EmbeddedPostgres = _
  private var db: JdbcBackend.Database           = _
  private var dataSourceRepo: DataSourceRepository = _
  private var fileSystem: LocalFileSystem        = _
  private var service: DataSourceService         = _

  private val owner = UserId(UUID.randomUUID().toString)
  private val user  = AuthenticatedUser(owner)

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()
    db             = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner) // HEL-1347: owner_id is a real FK to users
    val ctx        = new DbContext(db, db)
    dataSourceRepo = new DataSourceRepository(ctx)
    val tmpDir     = newTempDir("helio-schema-inference-regression")
    fileSystem     = new LocalFileSystem(tmpDir)
    service        = new DataSourceService(dataSourceRepo, fileSystem)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close()
    super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  private def cleanDb(): Unit = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"TRUNCATE TABLE data_sources RESTART IDENTITY CASCADE"))
  }


  "CSV source creation" should {

    "produce a DataType with exactly the fields named in the CSV header — no extras" in {
      cleanDb()
      // 3 data rows, 2 columns: "city" and "population"
      val csv   = "city,population\nLondon,9000000\nParis,2100000\nBerlin,3700000"
      val bytes = csv.getBytes(StandardCharsets.UTF_8)

      val src = await(service.createCsv("Cities", bytes, Vector.empty, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createCsv failed: $e")
      }

      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))

      // Exactly 2 fields — no fabricated extras
      schema should have size 2
      // Field names come from the header, not from any constant
      schema.map(_.name) should contain theSameElementsAs Seq("city", "population")
    }

    // HEL-893 design D1: renamed from "derive field types from the data rows, not from a
    // fallback constant" -- that framing pinned the OLD (broken) behavior, where "score" was
    // declared "integer" while every materialized row cell was a `String` (the exact
    // declared-vs-runtime defect HEL-893 removes). Every CSV column now declares "string",
    // matching what the row loader actually materializes -- verified below.
    "declare every CSV column string, matching what the row loader materializes" in {
      cleanDb()
      // "score" is all integers; "label" is strings -- both must materialize (and now declare)
      // the same runtime type, String.
      val csv   = "score,label\n10,alpha\n20,beta\n30,gamma"
      val bytes = csv.getBytes(StandardCharsets.UTF_8)

      val src = await(service.createCsv("Scores", bytes, Vector.empty, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createCsv failed: $e")
      }

      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))

      schema should have size 2
      val byName = schema.map(f => f.name -> f.`type`).toMap
      byName("score") shouldBe "string"
      byName("label") shouldBe "string"
    }
  }


  "Static source creation" should {

    "produce a DataType with exactly the fields declared in the column spec — no extras" in {
      cleanDb()
      val req = StaticDataSourceRequest(
        name    = "Lookup",
        `type`  = "static",
        columns = Vector(
          StaticColumnPayload("product_id", "integer"),
          StaticColumnPayload("product_name", "string")
        ),
        rows = Vector(
          Vector[JsValue](JsNumber(1), JsString("Widget")),
          Vector[JsValue](JsNumber(2), JsString("Gadget")),
          Vector[JsValue](JsNumber(3), JsString("Doohickey"))
        )
      )

      val src = await(service.createStatic(req, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createStatic failed: $e")
      }

      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))

      // Exactly 2 fields — matching the column spec
      schema should have size 2
      schema.map(_.name) should contain theSameElementsAs Seq("product_id", "product_name")
    }

    // HEL-893 design D2: renamed from "use the declared column types directly — no sniffing or
    // fabrication" -- that framing pinned the OLD (broken) behavior, where a declared
    // boolean/timestamp column backed by JsString cells reported types the stored rows never
    // materialized (`parseStaticRows` never consulted the declared type; both cells here are
    // JsString, which materializes as a Scala `String`). The registered schema now reflects the
    // materialized value's kind, not the caller's declared type.
    //
    // HEL-1076 design.md Decision 7's test-inventory: the original fixture declared `"flag":
    // "boolean"` backed by a `JsString("true")` cell -- that write is now genuinely REJECTED by
    // `DatasetRowValidator` (a boolean field requires an actual `JsBoolean`, no coercion), so a
    // string-backed "boolean" column can no longer be constructed through `createStatic` at all.
    // Corrected to a valid write: `flag` is now declared `boolean` with an actual `JsBoolean`
    // cell (which DOES materialize as `"boolean"`, matching its declared type -- there is no
    // longer any divergent case for `boolean` specifically, since a valid boolean cell always
    // materializes as boolean). The `ts` column keeps demonstrating the divergence this test
    // exists for: `timestamp` is declared, but a valid timestamp-shaped `JsString` cell still
    // materializes as `"string"` (declared type is never consulted for materialization).
    "derive the registered type from the stored cells' JSON kind, not the declared type" in {
      cleanDb()
      val req = StaticDataSourceRequest(
        name    = "Booleans",
        `type`  = "static",
        columns = Vector(
          StaticColumnPayload("flag", "boolean"),
          StaticColumnPayload("ts", "timestamp")
        ),
        rows = Vector(
          Vector[JsValue](JsBoolean(true), JsString("2024-01-01"))
        )
      )

      val src = await(service.createStatic(req, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createStatic failed: $e")
      }

      val byName = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher)).map(f => f.name -> f.`type`).toMap
      byName("flag") shouldBe "boolean"
      byName("ts")   shouldBe "string"
    }
  }
}
