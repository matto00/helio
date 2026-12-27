package com.helio.services.sources

import com.helio.api.protocols.sources.UpdateConnectorRequest
import com.helio.domain.connectors.{ConnectorAuthShape, ConnectorResolveContext, RestApiConnectorDriver}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.{ConnectorCompletionTokenRepository, ConnectorRepositorySupport}
import com.helio.services.ServiceError
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity}
import org.apache.pekko.http.scaladsl.server.Directives._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._

/** HEL-2274: real reads against two local fakes, each recording the Authorization header it receives. */
class ConnectorAddressRealReadSpec extends AnyWordSpec with Matchers with ConnectorRepositorySupport {

  private val Secret = "made-up-stored-value"

  private final class Fake(host: String) {
    private val seen = new ConcurrentLinkedQueue[String]()
    private val route = extractRequest { req =>
      seen.add(req.headers.find(_.is("authorization")).map(_.value).getOrElse(""))
      complete(HttpEntity(ContentTypes.`application/json`, "[]"))
    }
    private val binding = Await.result(Http()(typedSystem.classicSystem).newServerAt(host, 0).bind(route), 10.seconds)
    val url: String             = s"http://$host:${binding.localAddress.getPort}"
    def received: List[String]  = seen.asScala.toList
    def close(): Unit           = Await.ready(binding.unbind(), 10.seconds)
  }

  // Admits exactly the two loopback names the fakes bind to, never an address class.
  private val admitLoopbackNames: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost" || host == "127.0.0.1") false else ContentSourceSupport.isBlockedAddress(addr)

  private def service = new ConnectorEntityService(repo, isBlocked = admitLoopbackNames)

  private def read(c: Connector, user: AuthenticatedUser): Either[String, _] = {
    val driver = new RestApiConnectorDriver(connectorRepoOpt = Some(repo), credentialRepoOpt = Some(credentialRepo), isBlocked = admitLoopbackNames)
    await(driver.fetch(RestApiConfig(connectorId = c.id.value, endpoint = "/rows"), ConnectorResolveContext.Owned(user)))
  }

  private def create(user: AuthenticatedUser, baseUrl: String): Connector =
    await(repo.create(user.id, "conn", DataSourceKind.RestApi, baseUrl, """{"authType":"bearer"}""", Secret, "cred"))

  private def patchBaseUrl(c: Connector, user: AuthenticatedUser, url: String) =
    await(service.update(c.id, UpdateConnectorRequest(None, Some(url), None), user))

  private def withFakes(second: String = "localhost")(body: (Fake, Fake) => Unit): Unit = {
    val home = new Fake("localhost")
    val away = new Fake(second)
    try body(home, away)
    finally { home.close(); away.close() }
  }

  "a stored credential" should {
    for ((label, host) <- Seq("another port" -> "localhost", "another host" -> "127.0.0.1")) {
      s"never reach the second fake after a base-URL-only update to $label" in withFakes(host) { (home, away) =>
        val user = AuthenticatedUser(freshUser())
        val c    = create(user, home.url)
        read(c, user).isRight shouldBe true

        val outcome = patchBaseUrl(c, user, away.url)
        read(c, user).isRight shouldBe true

        away.received shouldBe empty
        home.received shouldBe List(s"Bearer $Secret", s"Bearer $Secret")
        outcome.left.toOption.get shouldBe a[ServiceError.BadRequest]
      }
    }

    "be replaced before the second fake is read, when the credential and the address move together" in withFakes() { (home, away) =>
      val user = AuthenticatedUser(freshUser())
      val c    = create(user, home.url)
      read(c, user).isRight shouldBe true
      await(service.rotateCredential(c.id, "made-up-next-value", user, Some(away.url))).isRight shouldBe true
      read(c, user).isRight shouldBe true

      home.received shouldBe List(s"Bearer $Secret")
      away.received shouldBe List("Bearer made-up-next-value")
    }

    "not follow a change of scheme at service level" in {
      val user = AuthenticatedUser(freshUser())
      val c    = create(user, "http://localhost:1/v1")
      patchBaseUrl(c, user, "https://localhost:1/v1").left.toOption.get shouldBe a[ServiceError.BadRequest]
      await(repo.findByIdOwned(c.id, user)).get.baseUrl shouldBe "http://localhost:1/v1"
    }
  }

  "a pending Connector's completion link" should {
    "still complete the Connector at its stored address after a refused move" in withFakes() { (home, away) =>
      val user       = AuthenticatedUser(freshUser())
      val completion = new ConnectorCompletionService(repo, new ConnectorCompletionTokenRepository(ctx))
      val shape      = ConnectorAuthShape.parse("""{"authType":"bearer"}""")
      val minted     = await(completion.createOrRemintPending("pending", DataSourceKind.RestApi, home.url, shape, user)).toOption.get
      val c          = await(repo.findByIdOwned(minted.connectorId, user)).get

      patchBaseUrl(c, user, away.url).isLeft shouldBe true
      await(completion.complete(minted.rawToken,"made-up-next-value", None)) shouldBe Right(())
      read(c, user).isRight shouldBe true

      home.received shouldBe List("Bearer made-up-next-value")
      away.received shouldBe empty
    }
  }
}
