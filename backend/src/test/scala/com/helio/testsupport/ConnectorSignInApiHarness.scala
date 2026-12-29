package com.helio.testsupport

import com.helio.api.ConnectorSignInSettings
import com.helio.api.http.SessionCookies
import com.helio.domain.connectors.AuthorizationCodeTokenSource
import com.helio.domain.model.{ApiTokenId, AuthenticatedUser, DataSourceKind, UserId}
import com.helio.infrastructure.email.AppOrigin
import com.helio.infrastructure.persistence.auth.ApiTokenRepository
import com.helio.services.oauth.{AuthorizationCodeTokens, OAuthTokenClient}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, Location, OAuth2BearerToken}
import org.apache.pekko.http.scaladsl.server.Route
import spray.json._

import scala.concurrent.Future
import scala.concurrent.duration._

/** HEL-2275: the assembled API over embedded Postgres with a [[FakeSignInProvider]] behind the token URL and the API, read over real
 *  sockets. Connectors that point at the fake (plain http) are inserted through the repository, since the API accepts `https` only. */
abstract class ConnectorSignInApiHarness extends ClientCredentialsApiHarness {

  protected lazy val provider: FakeSignInProvider = new FakeSignInProvider(fakes)(typedSystem.executionContext)

  protected val AccessToken = "helio_pat_sign_in_spec_fake_token"

  protected val AppUrl = "https://app.helio.test"
  protected val ApiUrl = "https://api.helio.test"

  protected lazy val tokenClient: OAuthTokenClient =
    new OAuthTokenClient(FakeOAuthServers.Loopback, FakeOAuthServers.Unblocked, Set("http"), 2.seconds)

  protected lazy val signInTokensSource: AuthorizationCodeTokens =
    new AuthorizationCodeTokens(connectors.oauthGrants, connectors, tokenClient)

  override protected def signInSource: Option[AuthorizationCodeTokenSource] = Some(signInTokensSource)

  override protected def signInSettings: ConnectorSignInSettings =
    ConnectorSignInSettings(apiUrl = Some(ApiUrl), appOrigin = AppOrigin.parse(AppUrl).toOption, tokenClient = Some(tokenClient))

  /** As [[signInSettings]], but with `http` addresses accepted at write, so a fake Connector can be edited through the API. */
  protected def fakeAddressSettings: ConnectorSignInSettings = signInSettings.copy(schemes = Set("http", "https"))

  override protected def tokenRepo: ApiTokenRepository = new ApiTokenRepository(ctx)(typedSystem.executionContext) {
    override def findUserByTokenHash(hash: String): Future[Option[(AuthenticatedUser, ApiTokenId)]] =
      Future.successful(Some(AuthenticatedUser(UserId(userA)) -> ApiTokenId("00000000-0000-0000-0000-0000000000d1")))
    override def findPrincipalByTokenHash(hash: String): Future[Option[(AuthenticatedUser, ApiTokenId, Option[Set[String]])]] =
      Future.successful(None)
    override def touchLastUsed(hash: String): Future[Unit] = Future.successful(())
  }

  protected def acConfig(authorizationUrl: String, tokenUrl: String, extra: (String, JsValue)*): JsObject = JsObject(
    "authType" -> JsString("oauth2_authorization_code"),
    "authorizationCode" -> JsObject(Map[String, JsValue](
      "authorizationUrl" -> JsString(authorizationUrl), "tokenUrl" -> JsString(tokenUrl), "clientId" -> JsString(ClientId),
      "clientAuth" -> JsString("basic")) ++ extra))

  protected def signInConnector(owner: String = userA): String =
    await(connectors.create(UserId(owner), "fake sign-in", DataSourceKind.RestApi, fakes.apiBase,
      acConfig(provider.authorizationUrl, fakes.tokenUrl, "scope" -> JsString("read")).compactPrint, Secret, "fake sign-in secret")).id.value

  /** A request with an access token and no cookie, as an agent sends it. */
  protected def asAgent(routes: Route, method: HttpMethod, path: String, body: Option[JsValue] = None): Reply = {
    val base = HttpRequest(method, path).addHeader(Authorization(OAuth2BearerToken(AccessToken)))
    body.fold(base)(b => base.withEntity(HttpEntity(ContentTypes.`application/json`, b.compactPrint))) ~> routes ~> check {
      Reply(status, responseAs[String])
    }
  }

  protected def startSignIn(routes: Route, connectorId: String, user: String = userA): String = {
    val reply = call(routes, HttpMethods.POST, s"/api/connectors/$connectorId/oauth/start", user = user)
    withClue(reply.text)(reply.status shouldBe StatusCodes.OK)
    reply.string("authorizationUrl")
  }

  /** The browser coming back from the provider; answers the status the app is redirected with. */
  protected def callback(routes: Route, params: Seq[(String, String)], user: Option[String] = Some(userA)): String = {
    val uri  = Uri("/api/connectors/oauth/callback").withQuery(Uri.Query(params: _*))
    val base = HttpRequest(HttpMethods.GET, uri)
    val sent = user.fold(base)(u => base.addHeader(Cookie(SessionCookies.Name -> tokenOf(u))))
    sent ~> routes ~> check {
      withClue(status.toString)(status shouldBe StatusCodes.Found)
      header[Location].get.uri.query().get("signIn").getOrElse("")
    }
  }

  /** Consent and callback by the Connector's owner. */
  protected def signIn(routes: Route, connectorId: String, user: String = userA): String = {
    val (code, state) = provider.authorize(startSignIn(routes, connectorId, user))
    callback(routes, Seq("code" -> code, "state" -> state), Some(user))
  }

  protected def sourceBody(connectorId: String): JsObject = JsObject(
    "name" -> JsString("signed-in source"), "type" -> JsString("rest_api"),
    "config" -> JsObject("connectorId" -> JsString(connectorId), "endpoint" -> JsString("/items")))

  protected def testBody(connectorId: String): JsObject = JsObject("connectorId" -> JsString(connectorId), "endpoint" -> JsString("/items"))

  protected def signInOf(routes: Route, connectorId: String): JsObject =
    call(routes, HttpMethods.GET, s"/api/connectors/$connectorId").field("signIn").asJsObject
}
