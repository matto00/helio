package com.helio.testsupport

import com.helio.domain.connectors.{AuthorizationCodeTokenSource, RestApiConnectorDriver}
import com.helio.domain.model.{DataSourceKind, UserId}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.oauth.{ClientCredentialsTokens, OAuthTokenClient}
import org.apache.pekko.http.scaladsl.model.{HttpMethod, StatusCode}
import org.apache.pekko.http.scaladsl.server.Route
import spray.json._

import java.util.Base64
import java.nio.charset.StandardCharsets.UTF_8

/** HEL-595: the assembled API over embedded Postgres, with the REST driver reading a [[FakeOAuthServers]] pair over real sockets.
 *  Connectors that point at the fake (plain http) are inserted through the repository, since the API accepts `https` only. */
abstract class ClientCredentialsApiHarness extends CorsExposeApiBase {

  /** Holds characters that differ between the raw, the form-encoded and the Basic-encoded forms. */
  protected val Secret   = "s3cr3t-Va:lu+e&%"
  protected val ClientId = "client id:1"

  protected lazy val fakes: FakeOAuthServers = new FakeOAuthServers()

  override protected def runRepo: PipelineRunRepository   = new PipelineRunRepository(ctx)
  override protected def auditRepo: AuditEventRepository = new AuditEventRepository(ctx)

  protected lazy val credentials: ConnectorCredentialRepository =
    new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider()))(typedSystem.executionContext)
  protected lazy val connectors: ConnectorRepository = new ConnectorRepository(ctx, credentials)(typedSystem.executionContext)

  /** The token cache of the assembled API's driver. */
  protected lazy val signInTokens: ClientCredentialsTokens = {
    val client = new OAuthTokenClient(FakeOAuthServers.Loopback, FakeOAuthServers.Unblocked, Set("http"))
    new ClientCredentialsTokens(client.fetch)(typedSystem.executionContext)
  }

  /** HEL-2275: where the driver reads an authorization-code Connector's token; only its spec has one. */
  protected def signInSource: Option[AuthorizationCodeTokenSource] = None

  private lazy val driver: RestApiConnectorDriver =
    new RestApiConnectorDriver(
      connectorRepoOpt = Some(connectors), credentialRepoOpt = Some(credentials),
      resolveHost = FakeOAuthServers.Loopback, isBlocked = FakeOAuthServers.Unblocked,
      clientCredentials = Some(signInTokens),
      authorizationCode = signInSource
    )
  override protected def restDriver: RestApiConnectorDriver = driver

  override def afterAll(): Unit = { fakes.stop(); super.afterAll() }

  protected def basicOf(id: String, secret: String): String = {
    def form(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
    "Basic " + Base64.getEncoder.encodeToString(s"${form(id)}:${form(secret)}".getBytes(UTF_8))
  }

  /** Every spelling of the secret that could travel. */
  protected def secretForms(secret: String = Secret): Seq[String] =
    Seq(secret, java.net.URLEncoder.encode(secret, "UTF-8"), basicOf(ClientId, secret).stripPrefix("Basic "))

  protected def block(tokenUrl: String, extra: (String, JsValue)*): JsObject =
    JsObject(Map[String, JsValue]("tokenUrl" -> JsString(tokenUrl), "clientId" -> JsString(ClientId), "clientAuth" -> JsString("basic")) ++ extra)

  protected def ccConfig(block: JsObject): JsObject = JsObject("authType" -> JsString("oauth2_client_credentials"), "clientCredentials" -> block)

  /** A stored client-credentials Connector of `owner` whose token URL and base URL are the fake's. */
  protected def fakeConnector(owner: String = userA, secret: String = Secret, tokenUrl: String = fakes.tokenUrl, baseUrl: String = fakes.apiBase): String =
    await(connectors.create(UserId(owner), "fake oauth", DataSourceKind.RestApi, baseUrl,
      ccConfig(block(tokenUrl)).compactPrint, secret, "fake oauth secret")).id.value

  protected case class Reply(status: StatusCode, text: String) {
    def json: JsObject                   = text.parseJson.asJsObject
    def field(name: String): JsValue     = json.fields(name)
    def message: String                  = json.fields.get("message").collect { case JsString(s) => s }.getOrElse("")
    def string(name: String): String     = json.fields.get(name).collect { case JsString(s) => s }.getOrElse("")
  }

  protected def call(routes: Route, method: HttpMethod, path: String, body: Option[JsValue] = None, user: String = userA): Reply =
    asUser(user, method, path, body.map(_.compactPrint)) ~> routes ~> check {
      Reply(status, responseAs[String])
    }
}
