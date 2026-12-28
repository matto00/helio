package com.helio.domain.connectors

import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.oauth.{ClientCredentialsTokens, OAuthTokenClient}
import com.helio.services.sources.PinnedExchange
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{FakeOAuthServers, TestSchemaUnits}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpRequest, HttpResponse, Uri}
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future, Promise}

/** HEL-595 D4: the driver's reads with a client-credentials token: every page carries it, one repeat after a refused cached token, and a
 *  connection test that stays within its limit. */
class RestClientCredentialsDriverSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll {

  import FakeOAuthServers._

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def ec: ExecutionContext                       = typedSystem.executionContext

  private lazy val fakes = new FakeOAuthServers()
  private val user       = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000009"))

  override def afterAll(): Unit = { fakes.stop(); super.afterAll() }

  private def connector: Connector = {
    val block = s"""{"authType":"oauth2_client_credentials","clientCredentials":{"tokenUrl":"${fakes.tokenUrl}","clientId":"id","clientAuth":"basic"}}"""
    Connector(ConnectorId("cc"), user.id, "cc", DataSourceKind.RestApi, fakes.apiBase, block, Some(ConnectorCredentialId("cred")), Instant.EPOCH, Instant.EPOCH)
  }

  private def driverWith(
      testDeadline: FiniteDuration = ConnectionTestFailure.TestDeadline,
      requestTimeout: FiniteDuration = PinnedExchange.RequestTimeout
  ): RestApiConnectorDriver = {
    val repo = new ConnectorRepository(null, null)(ec) {
      override def findByIdOwned(id: ConnectorId, u: AuthenticatedUser): Future[Option[Connector]] = Future.successful(Some(connector))
      override def findByIdInternal(id: ConnectorId): Future[Option[Connector]]                   = Future.successful(Some(connector))
    }
    val credentials = new ConnectorCredentialRepository(null, null)(ec) {
      override def decryptForUse(id: ConnectorCredentialId, ownerId: UserId): Future[Option[String]] = Future.successful(Some("shh-secret"))
    }
    val client = new OAuthTokenClient(Loopback, Unblocked, Set("http"))
    new RestApiConnectorDriver(
      connectorRepoOpt = Some(repo), credentialRepoOpt = Some(credentials), resolveHost = Loopback, isBlocked = Unblocked,
      connectionTestDeadline = testDeadline, clientCredentials = Some(new ClientCredentialsTokens(client.fetch)(ec)),
      requestTimeout = requestTimeout
    )
  }

  private def config(pagination: Option[RestPagination] = None, method: String = "GET"): RestApiConfig =
    RestApiConfig(connectorId = "cc", endpoint = "/items", method = method, pagination = pagination)

  private val owned = ConnectorResolveContext.Owned(user)

  private def engineRead(driver: RestApiConnectorDriver, c: RestApiConfig): Either[String, Int] =
    Await.result(driver.fetch(c, 100, ConnectorResolveContext.Internal)(ec).map(_.map(_.rows.size))(ec), 30.seconds)

  private def singleRead(driver: RestApiConnectorDriver): Either[String, Unit] =
    Await.result(driver.fetch(config(), owned).map(_.map(_ => ()))(ec), 30.seconds)

  private def pages(total: Int)(token: Seen => Boolean): Unit =
    fakes.apiReply.set { s =>
      val p = Uri.Query(s.query).get("page").fold(1)(_.toInt)
      Future.successful(
        if (!token(s)) json("""{"error":"invalid_token"}""", 401)
        else {
          val next = if (p < total) List(RawHeader("Link", s"""<${fakes.apiBase}/items?page=${p + 1}>; rel="next"""")) else Nil
          json(s"""[{"id":$p}]""", headers = next)
        })
    }

  private val linkPaging = Some(RestPagination.Link())

  private def resolvedInference(driver: RestApiConnectorDriver): Either[String, Any] =
    Await.result(driver.inferSchemaForResolvedConnector(config(), connector, TestSchemaUnits.unit())(ec), 30.seconds)

  private def after(time: FiniteDuration, reply: => HttpResponse): Future[HttpResponse] = {
    val later = Promise[HttpResponse]()
    system.scheduler.scheduleOnce(time) { later.success(reply); () }(ec)
    later.future
  }

  "a client-credentials read" should {

    "send the token on every page, fetching it once" in {
      fakes.reset()
      pages(3)(_ => true)
      engineRead(driverWith(), config(linkPaging)) shouldBe Right(3)
      fakes.apiRequests.map(_.authorization) shouldBe Vector.fill(3)(Some("Bearer access-token-1"))
      fakes.tokenRequests should have size 1
    }

    val reads: Seq[(String, RestApiConnectorDriver => Either[String, Any])] = Seq(
      "single request"   -> ((d: RestApiConnectorDriver) => singleRead(d)),
      "unpaged run read" -> ((d: RestApiConnectorDriver) => engineRead(d, config())),
      "paged run read"   -> ((d: RestApiConnectorDriver) => engineRead(d, config(linkPaging))),
      "POST run read"    -> ((d: RestApiConnectorDriver) => engineRead(d, config(method = "POST"))),
      "inference"        -> ((d: RestApiConnectorDriver) => Await.result(d.inferSchema(config(), owned)(ec), 30.seconds)),
      "resolved-Connector inference" -> ((d: RestApiConnectorDriver) => resolvedInference(d)),
      "connection test"  -> ((d: RestApiConnectorDriver) => Await.result(d.testConnection(config(), owned)(ec), 30.seconds))
    )

    reads.foreach { case (label, read) =>
      s"repeat a $label once with a new token when a cached one is refused" in {
        fakes.reset()
        val driver = driverWith()
        pages(1)(_ => true)
        read(driver).isRight shouldBe true
        val before = fakes.apiRequests.size
        pages(1)(s => !s.authorization.contains("Bearer access-token-1"))
        read(driver).isRight shouldBe true
        fakes.apiRequests.size - before shouldBe 2
        fakes.tokenRequests should have size 2
      }

      s"not repeat a $label whose token was fetched by this read" in {
        fakes.reset()
        pages(1)(_ => false)
        // Its own text, not the reconnect text an `oauth2` 401 gets (HEL-2266).
        read(driverWith()).left.toOption.get should include("HTTP 401")
        fakes.apiRequests should have size 1
        fakes.tokenRequests should have size 1
      }

      s"stop after one repeat when the API refuses every token, for a $label" in {
        fakes.reset()
        val driver = driverWith()
        pages(1)(_ => true)
        read(driver)
        val before = fakes.apiRequests.size
        pages(1)(_ => false)
        read(driver).left.toOption.get should include("401")
        fakes.apiRequests.size - before shouldBe 2
        fakes.tokenRequests should have size 2
      }
    }

    // One request limit covers both attempts: each answer takes 1.5 s of a 2 s limit, and the cached token is refused.
    for ((label, read) <- Vector[(String, RestApiConnectorDriver => Either[String, Any])](
           "single request"               -> ((d: RestApiConnectorDriver) => singleRead(d)),
           "resolved-Connector inference" -> ((d: RestApiConnectorDriver) => resolvedInference(d))
         )) {
      s"end a repeated $label within the request timeout" in {
        fakes.reset()
        val driver = driverWith(requestTimeout = 2.seconds)
        read(driver).isRight shouldBe true
        fakes.apiReply.set(s => after(1500.millis,
          if (s.authorization.contains("Bearer access-token-1")) json("{}", 401) else json("""[{"id":1}]""")))
        val started = System.nanoTime()
        read(driver).isLeft shouldBe true
        (System.nanoTime() - started).nanos should be < 2700.millis
      }
    }

    "name its own time limit, not the paging one, when a repeat has no time left to be sent" in {
      fakes.reset()
      val repeat = driverWith().issuer.issueRepeat(HttpRequest(uri = fakes.apiBase), () => None, 1024L, ReadReservations.Off)
      Await.result(repeat, 5.seconds) shouldBe Left("Read time limit exceeded")
      fakes.apiRequests shouldBe empty
    }

    "not repeat after a completed page, but drop the token for the next read" in {
      fakes.reset()
      val driver = driverWith()
      pages(1)(_ => true)
      engineRead(driver, config()).isRight shouldBe true
      // page 1 accepts the cached token, page 2 refuses it
      pages(2)(s => !s.query.contains("page=2"))
      val before = fakes.apiRequests.size
      engineRead(driver, config(linkPaging)).left.toOption.get should include("401")
      fakes.apiRequests.size - before shouldBe 2
      pages(1)(_ => true)
      engineRead(driver, config())
      fakes.tokenRequests should have size 2
    }

    "fail with the sign-in message without calling the API when the token URL refuses" in {
      fakes.reset()
      fakes.tokenReply.set((_, _) => Future.successful(json("""{"error":"invalid_client"}""", 401)))
      singleRead(driverWith()) shouldBe Left(OAuthTokenMessages.Refused)
      engineRead(driverWith(), config(linkPaging)) shouldBe Left(OAuthTokenMessages.Refused)
      fakes.apiRequests shouldBe empty
    }

    "answer a connection test within its limit, token fetch included" in {
      fakes.reset()
      fakes.tokenReply.set((_, _) => Promise[HttpResponse]().future)
      val started = System.nanoTime()
      Await.result(driverWith(700.millis).testConnection(config(), owned)(ec), 20.seconds) shouldBe
        Left(ConnectionTestFailure.timeoutMessage(700.millis))
      (System.nanoTime() - started).nanos should be < 4.seconds
    }

    "answer a connection test within its limit, the repeat included" in {
      fakes.reset()
      val driver = driverWith(1500.millis)
      pages(1)(_ => true)
      Await.result(driver.testConnection(config(), owned)(ec), 20.seconds) shouldBe Right(())
      fakes.apiReply.set(_ => Future.successful(json("{}", 401)))
      fakes.tokenReply.set((_, _) => Promise[HttpResponse]().future)
      val started = System.nanoTime()
      Await.result(driver.testConnection(config(), owned)(ec), 20.seconds) shouldBe Left(ConnectionTestFailure.timeoutMessage(1500.millis))
      (System.nanoTime() - started).nanos should be < 5.seconds
    }
  }
}
