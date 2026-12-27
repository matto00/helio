package com.helio.domain.connectors

import com.helio.api.protocols.sources.{CompletionLookupRequest, CompletionRequest, CreateConnectorRequest, RotateConnectorCredentialRequest}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.oauth.{ClientCredentialsTokens, OAuthTokenClient}
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{FakeOAuthServers, RootLogCapture}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future, Promise}

/** HEL-595 design D3 (amendment): the client secret's spellings kept beside a token are for redaction only. Nothing that can be printed
 *  shows them: not a carrying value's `toString`, not the composed request, and no log line or error of a read, at any log level. */
class RestSignInPrintingSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll {

  import FakeOAuthServers._

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def ec: ExecutionContext                       = typedSystem.executionContext

  private lazy val fakes = new FakeOAuthServers()
  private val Secret     = "pr1nt-s3cret+v:lue"
  private val ClientId   = "printing-client"
  private val Basic      = Base64.getEncoder.encodeToString("printing-client:pr1nt-s3cret%2Bv%3Alue".getBytes("UTF-8"))
  private val Forms      = Vector(Secret, "pr1nt-s3cret%2Bv%3Alue", Basic)
  private val user       = AuthenticatedUser(UserId("00000000-0000-0000-0000-00000000000a"))

  override def afterAll(): Unit = { fakes.stop(); super.afterAll() }

  private def connector(baseUrl: String = fakes.apiBase): Connector = {
    val block = s"""{"authType":"oauth2_client_credentials","clientCredentials":{"tokenUrl":"${fakes.tokenUrl}","clientId":"$ClientId","clientAuth":"basic"}}"""
    Connector(ConnectorId("print"), user.id, "print", DataSourceKind.RestApi, baseUrl, block, Some(ConnectorCredentialId("cred")), Instant.EPOCH, Instant.EPOCH)
  }

  private def driver(baseUrl: String = fakes.apiBase): RestApiConnectorDriver = {
    val repo = new ConnectorRepository(null, null)(ec) {
      override def findByIdOwned(id: ConnectorId, u: AuthenticatedUser): Future[Option[Connector]] = Future.successful(Some(connector(baseUrl)))
    }
    val credentials = new ConnectorCredentialRepository(null, null)(ec) {
      override def decryptForUse(id: ConnectorCredentialId, ownerId: UserId): Future[Option[String]] = Future.successful(Some(Secret))
    }
    val client = new OAuthTokenClient(Loopback, Unblocked, Set("http"))
    new RestApiConnectorDriver(
      connectorRepoOpt = Some(repo), credentialRepoOpt = Some(credentials), resolveHost = Loopback, isBlocked = Unblocked,
      connectionTestDeadline = 2.seconds, clientCredentials = Some(new ClientCredentialsTokens(client.fetch)(ec)),
      requestTimeout = 2.seconds
    )
  }

  private val config = RestApiConfig(connectorId = "print", endpoint = "/items")

  private def read(d: RestApiConnectorDriver): Either[String, Unit] =
    Await.result(d.fetch(config, ConnectorResolveContext.Owned(user)).map(_.map(_ => ()))(ec), 30.seconds)

  private def clean(printed: Iterable[String], also: String*): Unit =
    printed.foreach(line => (Forms ++ also).foreach(f => line should not include f))

  "the values a redaction string rides on" should {

    val issued = IssuedToken("tok-printed", fromCache = false, Forms)

    "not print one from their own toString" in {
      val resolved = ResolvedCredential(issued.value, Some(issued))
      clean(Seq(issued.toString, resolved.toString, Some(issued).toString, Right(resolved).toString), "tok-printed")
    }

    "not print one from the composed request, its attributes included" in {
      val request = RestRequestComposer.composeRequest(config, connector(), issued.value, signIn = Some(ResolvedCredential(issued.value, Some(issued)))).toOption.get
      // The values a request carries: the secret and its Basic value (encoded spellings are matched, not stored).
      RestTokenRedaction.valuesOf(request) should contain allElementsOf Vector(Secret, Basic)
      // Pekko's own Authorization header prints the token, for every bearer Connector; the client secret is in no header.
      clean(Seq(request.toString, request.attributes.toString, request.attributes.values.mkString(" ")))
      clean(Seq(request.attributes.toString), "tok-printed")
      request.attribute(RestSignIn.Key).map(_.getClass) shouldBe Some(classOf[AtomicBoolean])
    }
  }

  "the request classes that carry the client secret" should {
    "not print it, nor a completion token, from their own toString" in {
      clean(
        Seq(
          CreateConnectorRequest("n", "rest_api", "https://a.test", None, Secret),
          RotateConnectorCredentialRequest(Secret, Some("https://a.test")),
          CompletionRequest("completion-token-value", Secret),
          CompletionLookupRequest("completion-token-value")
        ).map(r => Some(r).toString),
        "completion-token-value"
      )
    }
  }

  "a client-credentials read" should {

    "write no secret spelling and no token to any log line or error, whatever goes wrong" in {
      val cases: Seq[(String, () => Unit)] = Seq(
        "success"            -> (() => fakes.reset()),
        "an echoing 400"     -> (() => fakes.apiReply.set(s => Future.successful(json(s"""{"message":"${s.authorization.getOrElse("")} $Secret $Basic"}""", 400)))),
        "a 401"              -> (() => fakes.apiReply.set(_ => Future.successful(json("{}", 401)))),
        "a reply not JSON"   -> (() => fakes.apiReply.set(_ => Future.successful(json(s"$Secret not json")))),
        "no answer"          -> (() => fakes.apiReply.set(_ => Promise[HttpResponse]().future)),
        "a refused sign-in"  -> (() => fakes.tokenReply.set((_, _) => Future.successful(json(s"""{"error":"invalid_client","d":"$Secret $Basic"}""", 401))))
      )
      cases.foreach { case (label, script) =>
        fakes.reset()
        script()
        val (errors, lines) = RootLogCapture.during {
          val d = driver()
          Seq(read(d), Await.result(d.testConnection(config, ConnectorResolveContext.Owned(user))(ec), 30.seconds)).map(_.toString)
        }
        withClue(label)(clean(errors ++ lines, "access-token-1"))
      }
      // A connection that is refused, and a base URL the request cannot be sent to.
      fakes.reset()
      val (errors, lines) = RootLogCapture.during(Seq(read(driver("http://api.fake.test:1")).toString))
      clean(errors ++ lines, "access-token-1")
    }
  }
}
