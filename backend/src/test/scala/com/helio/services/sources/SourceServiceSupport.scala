package com.helio.services.sources

import com.helio.api.protocols.sources.RestApiConfigPayload
import com.helio.api.protocols.sources.SqlSourceConfigPayload
import com.helio.testsupport.SqlTestTls
import com.helio.services.sources.SourceService
import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.{ConnectorCompletionTokenRepository, ConnectorRepository, DataSourceRepository}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.testkit.HelioRouteTest
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json._
import java.net.InetAddress
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}
import scala.util.{Success, Try}

/** Shared fixtures and setup of [[SourceServiceSpec]] (HEL-1975: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait SourceServiceSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected implicit val mat: Materializer                 = SystemMaterializer(typedSystem).materializer

  protected var embeddedPostgres: EmbeddedPostgres   = _
  protected var db: JdbcBackend.Database             = _
  protected var dataSourceRepo: DataSourceRepository = _
  protected var connectorRepo: ConnectorRepository   = _
  protected var completionTokenRepo: ConnectorCompletionTokenRepository = _
  protected var completionService: ConnectorCompletionService = _

  protected val owner = UserId(UUID.randomUUID().toString)
  protected val user  = AuthenticatedUser(owner)

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()
    db             = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx        = new DbContext(db, db)
    dataSourceRepo = new DataSourceRepository(ctx)
    connectorRepo  = new ConnectorRepository(ctx, new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider())))
    completionTokenRepo = new ConnectorCompletionTokenRepository(ctx)
    completionService   = new ConnectorCompletionService(connectorRepo, completionTokenRepo)
    // HEL-822: SourceService.createRest's bare-url dual-support path now writes a real
    // `connectors`/`connector_credentials` row FK'd to `users` — seed one for `owner` (this
    // spec never needed a real `users` row before HEL-822).
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES (${owner.value}::uuid, ${s"${owner.value}@sourceservicespec.test"}, now())"""))
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected def cleanDb(): Unit = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"TRUNCATE TABLE data_sources RESTART IDENTITY CASCADE"))
  }

  /** A SQL config that queries the embedded Postgres instance itself — same pattern
   *  `SqlConnectorSpec.liveConfig` uses, so `SqlConnectorDriver.execute` runs a real query. */
  protected def sqlConfig(query: String): SqlSourceConfigPayload =
    SqlTestTls.insecure(SqlSourceConfigPayload(
      dialect  = "postgresql",
      host     = "localhost",
      port     = embeddedPostgres.getPort,
      database = "postgres",
      user     = "postgres",
      password = "postgres",
      query    = query
    ))

  /** A `RestApiConnectorDriver` whose response is driven by an in-memory function rather than a real HTTP
   *  request. `RestApiConnectorDriver.inferSchema`/the trait `fetch(config, maxRows)` both delegate to the
   *  single-arg `fetch(config)`, which honors `fetchOverride` (see `RestApiConnectorDriver.scala`), so this
   *  is a faithful unit-level stand-in for both `SourceService`'s SPI-routed calls. */
  protected def restConnector(response: Either[String, JsValue]): RestApiConnectorDriver =
    new RestApiConnectorDriver(fetchOverride = Some(_ => Future.successful(response)))

  // HEL-952 task 8.1b: admits this spec's known-safe "localhost" SQL host past the egress guard
  // (real, unmodified isBlockedAddress for every other host) — repairs the createSql/inferSql/
  // refresh(SQL) coverage below now that SqlConnectorDriver.connect enforces the guard.
  protected val admitLocalhostSql: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  protected def service(connector: RestApiConnectorDriver): SourceService =
    new SourceService(dataSourceRepo, connector, connectorRepo = connectorRepo, sqlIsBlocked = admitLocalhostSql)

  // HEL-952 skeptic-final-1 CR1: a fake resolver mapping one synthetic hostname per blocked
  // class to a real disallowed address, `isBlocked` left as the REAL default denylist —
  // mirrors `RestConnectorEgressGuardSpec.resolverFor` exactly. Used only by the create-time
  // rejection block below, never by the "still works" tests above (which rely on
  // admitLocalhostSql + real DNS for "localhost").
  protected def resolverFor(host: String, addr: String): String => Try[Array[InetAddress]] =
    h => if (h == host) Success(Array(InetAddress.getByName(addr))) else ContentSourceSupport.defaultResolveHost(h)

  protected def serviceWithSqlResolver(resolveHost: String => Try[Array[InetAddress]]): SourceService =
    new SourceService(dataSourceRepo, restConnector(Right(JsArray())), connectorRepo = connectorRepo, sqlResolveHost = resolveHost)

  protected def sourceCount(): Int = await(dataSourceRepo.findAll(owner, Page(offset = 0, limit = 1000))).total

  protected val restConfigPayload =
    RestApiConfigPayload(url = Some("http://example.invalid/data"), method = Some("GET"), auth = None, headers = None)


}
