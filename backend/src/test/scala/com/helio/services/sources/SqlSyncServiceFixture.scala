package com.helio.services.sources

import com.helio.domain.connectors.{SqlPoolRegistry, SqlReadCaps, SqlRowsClaim}
import com.helio.domain.engine.SourceReadLimitException
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SqlSyncState}
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{SqlTestTls, UserSeeding}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.net.InetAddress
import java.sql.Connection
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Success, Try}

/** HEL-2279: the sync service over a real database. Helio's own tables are in an embedded Postgres; the source's table is wherever
 *  [[sourceConnection]] points, by default the same server, reached over the SQL connector like any user's database. */
trait SqlSyncServiceFixture extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var pg: EmbeddedPostgres               = _
  protected var helioDb: JdbcBackend.Database      = _
  protected var repo: DataSourceRepository         = _
  private var others: Vector[JdbcBackend.Database] = Vector.empty

  protected val owner = UserId(UUID.randomUUID().toString)
  protected val user  = AuthenticatedUser(owner)
  private val names   = new AtomicInteger

  override def beforeAll(): Unit = {
    super.beforeAll()
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration").load().migrate()
    helioDb = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    repo = new DataSourceRepository(new DbContext(helioDb, helioDb))
    UserSeeding.seedUsers(helioDb, owner)
  }

  override def afterAll(): Unit = {
    (others :+ helioDb).foreach(db => if (db != null) db.close())
    if (pg != null) pg.close()
    super.afterAll()
  }

  /** A second backend instance's repository: its own pool on the same database. */
  protected def otherRepo(limit: Option[Int] = None): DataSourceRepository = {
    val db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(5))
    others = others :+ db
    limit.fold(new DataSourceRepository(new DbContext(db, db)))(n =>
      new DataSourceRepository(new DbContext(db, db), storedRowsCap = StoredRowsCap.Default.copy(maxRows = n)))
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

  protected def sourceConnection(): Connection = pg.getPostgresDatabase.getConnection

  /** Runs statements in the source's database, each committed on its own. */
  protected def exec(statements: String*): Unit = {
    val connection = sourceConnection()
    try {
      val statement = connection.createStatement()
      statements.foreach(statement.execute)
    } finally connection.close()
  }

  protected def newTable(columns: String): String = {
    val table = s"src_${names.incrementAndGet()}"
    exec(s"CREATE TABLE $table ($columns)")
    table
  }

  protected def sourceConfig(query: String, column: String, rowCap: Option[Int]): SqlSourceConfig =
    SqlTestTls.insecure(SqlSourceConfig("postgresql", "source.test", pg.getPort, "postgres", "postgres", "postgres", query, rowCap,
      syncMode = Some(WebhookSyncMode.Incremental), cursorColumn = Some(column)))

  protected def newSource(query: String, column: String = "id", rowCap: Option[Int] = None): SqlSource = {
    val now    = Instant.now()
    val source = SqlSource(DataSourceId(UUID.randomUUID().toString), "orders", owner, now, now, config = sourceConfig(query, column, rowCap))
    await(repo.insert(source, user))
    source
  }

  protected val resolve: String => Try[Array[InetAddress]] = _ => Success(Array(InetAddress.getByName("127.0.0.1")))

  protected def service(repository: DataSourceRepository = repo, caps: SqlReadCaps = SqlReadCaps.engine,
                        beforeWrite: () => Future[Unit] = () => Future.unit): SqlSyncService =
    new SqlSyncService(repository, resolve, (_, _) => false, new SqlPoolRegistry(), caps, beforeWrite)

  protected def sync(source: SqlSource, by: SqlSyncService = service(), claim: SqlRowsClaim = SqlRowsClaim.default): Unit =
    await(by.sync(source, claim))

  /** The text a run would show for the refusal of this sync. */
  protected def refusal(source: SqlSource, by: SqlSyncService = service()): String =
    intercept[SourceReadLimitException](sync(source, by)).getMessage

  protected def named(message: String): String = s"""Source "orders": $message"""

  /** The live rows, oldest first. */
  protected def stored(source: SqlSource): Vector[JsObject] =
    await(repo.readStoredWebhookRows(source.id)).deliveries
      .flatMap(d => d.rows.parseJson.asInstanceOf[JsArray].elements.drop(d.skippedRows).map(_.asJsObject))

  protected def column(source: SqlSource, name: String): Vector[String] = stored(source).map(_.fields(name) match {
    case JsString(s) => s
    case other       => other.compactPrint
  })

  protected def ids(source: SqlSource): Vector[Int] = column(source, "id").map(_.toInt).sorted

  protected def state(source: SqlSource): SqlSyncState = await(repo.sqlSyncState(owner, source.id)).getOrElse(fail("no state"))

  protected def payloads(source: SqlSource): Vector[Int] =
    await(helioDb.run(sql"SELECT row_count FROM webhook_payloads WHERE data_source_id = ${source.id.value} ORDER BY seq".as[Int]))
}
