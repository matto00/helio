package com.helio.domain.connectors

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import spray.json._

import java.net.InetAddress
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** HEL-504 (5.3, 5.4, 5.5, 5.8): the real REST driver against a local stub that plays the Sheets API. The Sheets base URL the driver pins to is the
 *  stub's; the token source is a recording fake, so no Google account, token or network is involved. */
class GoogleSheetsDriverReadSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "google-sheets-driver-read-spec")
  private implicit val ec: ExecutionContext              = typedSystem.executionContext

  private val OwnerA  = UserId("00000000-0000-0000-0000-0000000000aa")
  private val CallerB = AuthenticatedUser(UserId("00000000-0000-0000-0000-0000000000bb"))
  private val Bearer  = "bearer-secret"

  /** Every request the stub received: method, path and the Authorization header. */
  private final case class Seen(method: String, path: String, authorization: Option[String])
  private val seen = new ConcurrentLinkedQueue[Seen]()

  /** Every token request: the owner and the provider asked for. */
  private val tokenCalls = new ConcurrentLinkedQueue[(UserId, String)]()
  @volatile private var tokenAnswer: UserId => Either[String, String] = owner => Right(s"tok-${owner.value}")

  private val source = new ConnectorTokenSource {
    override def accessTokenFor(owner: UserId, provider: String): Future[Either[String, String]] = {
      tokenCalls.add((owner, provider))
      Future.successful(tokenAnswer(owner))
    }
  }

  private var binding: Http.ServerBinding = _
  private var port: Int                   = _
  private var driver: RestApiConnectorDriver = _
  private var driverWithoutSource: RestApiConnectorDriver = _

  private def handle(req: HttpRequest): Future[HttpResponse] = {
    val auth = req.headers.find(_.lowercaseName == "authorization").map(_.value)
    seen.add(Seen(req.method.value, req.uri.path.toString, auth))
    val path = req.uri.path.toString
    def echoed(status: StatusCode) =
      HttpResponse(status, entity = HttpEntity(ContentTypes.`application/json`, s"""{"error":"bad header ${auth.getOrElse("")}"}"""))
    val response =
      if (path.contains("/denied") || path == "/echo") echoed(StatusCodes.Unauthorized)
      // HEL-2313, HEL-2331: a `403`, a `429` and a `5xx` are answered with fixed texts, so the redaction proof uses a status that still quotes
      // the reply.
      else if (path.contains("/broken")) echoed(StatusCodes.Conflict)
      else HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, """{"range":"S!A1:B3","values":[["name","qty"],["a",1],["b"]]}"""))
    Future.successful(response)
  }

  private def sheets(id: String, baseUrl: String, config: String = """{"authType":"oauth2","oauthProvider":"google_sheets"}""", owner: UserId = OwnerA): Connector =
    Connector(ConnectorId(id), owner, id, DataSourceKind.RestApi, baseUrl, config, Some(ConnectorCredentialId("cred")), Instant.EPOCH, Instant.EPOCH)

  private lazy val connectors: Map[String, Connector] = Map(
    "sheets"      -> sheets("sheets", s"http://localhost:$port/v4"),
    "sheets-slash" -> sheets("sheets-slash", s"http://localhost:$port/v4/"),
    "sheets-evil" -> sheets("sheets-evil", s"http://localhost:$port/other"),
    "sheets-none" -> sheets("sheets-none", s"http://localhost:$port/v4", config = """{"authType":"oauth2"}"""),
    "sheets-gh"   -> sheets("sheets-gh", s"http://localhost:$port/v4", config = """{"authType":"oauth2","oauthProvider":"github"}"""),
    "bearer"      -> sheets("bearer", s"http://localhost:$port", config = """{"authType":"bearer"}""")
  )

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind(handle _), 10.seconds)
    port = binding.localAddress.getPort
    val connectorRepo = new ConnectorRepository(null, null) {
      override def findByIdInternal(id: ConnectorId): Future[Option[Connector]] = Future.successful(connectors.get(id.value))
      override def findByIdOwned(id: ConnectorId, user: AuthenticatedUser): Future[Option[Connector]] = Future.successful(connectors.get(id.value))
    }
    val credentialRepo = new ConnectorCredentialRepository(null, null) {
      override def decryptForUse(id: ConnectorCredentialId, ownerId: UserId): Future[Option[String]] = Future.successful(Some(Bearer))
    }
    val blocked = (host: String, addr: InetAddress) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
    driver = new RestApiConnectorDriver(
      connectorRepoOpt = Some(connectorRepo), credentialRepoOpt = Some(credentialRepo), isBlocked = blocked,
      tokenSource = Some(source), sheetsBaseUrl = s"http://localhost:$port/v4"
    )
    driverWithoutSource = new RestApiConnectorDriver(
      connectorRepoOpt = Some(connectorRepo), credentialRepoOpt = Some(credentialRepo), isBlocked = blocked, sheetsBaseUrl = s"http://localhost:$port/v4"
    )
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    typedSystem.terminate()
    super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  private def reset(): Unit = {
    seen.clear(); tokenCalls.clear()
    tokenAnswer = owner => Right(s"tok-${owner.value}")
  }

  private def config(connectorId: String, endpoint: String = "/spreadsheets/s1/values/A1", extra: RestApiConfig => RestApiConfig = identity) =
    extra(RestApiConfig(connectorId = connectorId, endpoint = endpoint, rootSelector = Some("values"), rowShape = Some(RowShape.HeaderRow)))

  private val expectedRows =
    Vector(JsObject("name" -> JsString("a"), "qty" -> JsNumber(1)), JsObject("name" -> JsString("b"), "qty" -> JsNull))

  "a Sheets read" should {
    "send the OWNER's token as a Bearer header and return the shaped rows, for an Owned and an Internal read" in {
      reset()
      val owned = await(driver.fetch(config("sheets"), 100, ConnectorResolveContext.Owned(CallerB)))
      owned.map(_.rows) shouldBe Right(expectedRows)
      val internal = await(driver.fetch(config("sheets"), 100, ConnectorResolveContext.Internal))
      internal.map(_.rows) shouldBe Right(expectedRows)
      tokenCalls.asScala.toVector shouldBe Vector((OwnerA, "google_sheets"), (OwnerA, "google_sheets"))
      seen.asScala.map(_.authorization).toVector shouldBe Vector(Some(s"Bearer tok-${OwnerA.value}"), Some(s"Bearer tok-${OwnerA.value}"))
      seen.asScala.map(_.path).toVector shouldBe Vector("/v4/spreadsheets/s1/values/A1", "/v4/spreadsheets/s1/values/A1")
    }

    "read a connector whose base URL carries a trailing slash" in {
      reset()
      await(driver.fetch(config("sheets-slash"), 100, ConnectorResolveContext.Internal)).map(_.rows) shouldBe Right(expectedRows)
    }

    "infer the schema from the header names" in {
      reset()
      val schema = await(driver.inferSchema(config("sheets"), ConnectorResolveContext.Owned(CallerB))).toOption.get
      schema.fields.map(_.name) shouldBe Vector("name", "qty")
    }

    "answer a curated, token-free error for each token failure and for a missing token source" in {
      reset()
      tokenAnswer = _ => Left(GoogleSheetsMessages.NotConnected)
      await(driver.fetch(config("sheets"), 100, ConnectorResolveContext.Internal)) shouldBe
        Left(GoogleSheetsMessages.NotConnected)
      seen.size shouldBe 0
      await(driverWithoutSource.fetch(config("sheets"), 100, ConnectorResolveContext.Internal)) shouldBe
        Left("Google Sheets reads are not configured on this server")
      await(driverWithoutSource.testConnection(config("sheets"), ConnectorResolveContext.Internal)) shouldBe
        Left("Google Sheets reads are not configured on this server")
      seen.size shouldBe 0
    }
  }

  "the read-only pin" should {
    def refused(name: String, c: RestApiConfig, connectorId: String = "sheets"): Unit =
      s"refuse $name before any token is read or request is sent" in {
        reset()
        val read = await(driver.fetch(c.copy(connectorId = connectorId), 100, ConnectorResolveContext.Internal))
        read.isLeft shouldBe true
        read.left.toOption.get should not include "tok-"
        tokenCalls.size shouldBe 0
        seen.size shouldBe 0
        await(driver.testConnection(c.copy(connectorId = connectorId), ConnectorResolveContext.Internal)).isLeft shouldBe true
        await(driver.inferSchema(c.copy(connectorId = connectorId), ConnectorResolveContext.Internal)).isLeft shouldBe true
        tokenCalls.size shouldBe 0
        seen.size shouldBe 0
      }

    refused("a POST", config("sheets", extra = _.copy(method = "POST")))
    refused("a body", config("sheets", extra = _.copy(body = Some("{}"))))
    refused("pagination", config("sheets", extra = _.copy(pagination = RestPagination.parse("""{"style":"page","pageSizeParam":"size","pageSize":4}""".parseJson).toOption)))
    refused("another base URL", config("sheets-evil"), connectorId = "sheets-evil")
    refused("an oauth2 connector without a provider", config("sheets-none"), connectorId = "sheets-none")
    refused("an oauth2 connector with another provider", config("sheets-gh"), connectorId = "sheets-gh")
  }

  "token redaction" should {
    val logAppender = new ListAppender[ILoggingEvent]()

    "replace the access token in an upstream error text and keep it out of every log line" in {
      reset()
      val driverLogger = LoggerFactory.getLogger(classOf[RestApiConnectorDriver]).asInstanceOf[Logger]
      logAppender.start(); driverLogger.addAppender(logAppender)
      try {
        val token = s"tok-${OwnerA.value}"
        val read  = await(driver.fetch(config("sheets", endpoint = "/spreadsheets/broken/values/A1"), 100, ConnectorResolveContext.Internal))
        read.isLeft shouldBe true
        read.left.toOption.get should startWith("HTTP 409:")
        read.left.toOption.get should include("[redacted]")
        read.left.toOption.get should not include token
        val test = await(driver.testConnection(config("sheets", endpoint = "/spreadsheets/broken/values/A1"), ConnectorResolveContext.Internal))
        test.left.toOption.get should not include token
        val infer = await(driver.inferSchema(config("sheets", endpoint = "/spreadsheets/broken/values/A1"), ConnectorResolveContext.Internal))
        infer.left.toOption.get should not include token
        // A 401 is not quoted at all: it reads as revoked access, after one request per read.
        seen.clear()
        val denied = config("sheets", endpoint = "/spreadsheets/denied/values/A1")
        await(driver.fetch(denied, 100, ConnectorResolveContext.Internal)) shouldBe Left(GoogleSheetsMessages.Reconnect)
        await(driver.testConnection(denied, ConnectorResolveContext.Internal)) shouldBe Left(GoogleSheetsMessages.Reconnect)
        await(driver.inferSchema(denied, ConnectorResolveContext.Internal)) shouldBe Left(GoogleSheetsMessages.Reconnect)
        seen.size shouldBe 3
        logAppender.list.asScala.map(_.getFormattedMessage).mkString("\n") should not include token
      } finally driverLogger.detachAppender(logAppender)
    }

    "leave a bearer connector's error text byte-identical" in {
      reset()
      val read = await(driver.fetch(RestApiConfig(connectorId = "bearer", endpoint = "/echo"), 100, ConnectorResolveContext.Internal))
      read shouldBe Left(s"""HTTP 401: {"error":"bad header Bearer $Bearer"}""")
    }
  }
}
