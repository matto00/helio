package com.helio.api.protocols.sources

import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import com.helio.domain.model._
import com.helio.services.oauth.ConnectorSignInStatus
import spray.json._

//
// Distinct from `ConnectorProtocol.scala` (HEL-484/825, `GET /api/connector-types`
// metadata) -- see design.md Decision 7. `ConnectorMeta` structurally cannot carry
// a secret: no field here is capable of holding the raw or ciphertext credential
// value, mirroring `ConnectorCredentialMeta`'s own doc comment.

/** Wire shape for a persisted Connector -- id/name/kind/baseUrl/config/timestamps
 *  only. Never the credential value in any form. */
final case class ConnectorMeta(
    id: String,
    ownerId: String,
    name: String,
    kind: String,
    baseUrl: String,
    config: JsValue,
    createdAt: String,
    updatedAt: String,
    dependentCount: Int,
    // HEL-955 design.md D1/D10: structural pendingness (credentialId.isEmpty), plus the
    // owner-visible completion signal -- surfaced on the owner-facing connectors list (task 6.3).
    pending: Boolean,
    completedAt: Option[String],
    completedBy: Option[String],
    // HEL-2275 D10: present for an `oauth2_authorization_code` Connector only. No token, state or secret is in it.
    signIn: Option[ConnectorSignInStatus] = None
)

final case class ConnectorsResponse(items: Vector[ConnectorMeta])

/** HEL-828 design.md Decision 6: a dedicated, explicitly allow-listed projection of a
 *  Connector for agent-facing surfaces (list_connectors, workspace-context fan-outs) —
 *  `id`/`name`/`kind`/`host` ONLY, built by naming exactly those four fields off the domain
 *  `Connector`. NEVER derived from `ConnectorMeta`/`ConnectorAuthShape` by omission or
 *  subtraction — `config`/`defaultHeaders`/`authType` are never read into this type's
 *  construction at all, because `ConnectorAuthShape.defaultHeaders` is free-form,
 *  user-supplied header data that can itself hold a credential-shaped value (e.g. a custom
 *  `Authorization` header). `host` = the Connector's `baseUrl`. */
final case class ConnectorSummary(
    id: String,
    name: String,
    kind: String,
    host: String,
    // HEL-955 design.md D4a/D6: an agent must not mistake a pending Connector for a usable one.
    // No field describing the auth shape a human is mid-configuring, and never the completion
    // token -- see D6.
    pending: Boolean,
    // HEL-2275 D10: true only while the Connector's owner has to sign in at a provider before it can be read.
    needsSignIn: Boolean = false
)

object ConnectorSummary {
  def fromDomain(connector: Connector, signIn: Option[ConnectorSignInStatus] = None): ConnectorSummary =
    ConnectorSummary(
      id      = connector.id.value,
      name    = connector.name,
      kind    = connector.kind,
      host    = connector.baseUrl,
      pending = connector.isPending,
      needsSignIn = signIn.exists(_.needsSignIn)
    )
}

/** Create request -- accepts the credential value once, at creation time only.
 *  Never echoed back on any response. */
final case class CreateConnectorRequest(
    name: String,
    kind: String,
    baseUrl: String,
    config: Option[JsValue],
    credential: String
) {
  // HEL-595 D3: a request that carries the client secret prints none of its content.
  override def toString: String = "CreateConnectorRequest(<redacted>)"
}

/** Update request -- non-secret fields only. Deliberately has NO credential
 *  field: `ConnectorEntityRoutes` inspects the raw request body for a
 *  credential/secret key and rejects it with 400 (design.md Decision 3)
 *  before this type is ever unmarshalled from a body containing one. */
final case class UpdateConnectorRequest(
    name: Option[String],
    baseUrl: Option[String],
    config: Option[JsValue]
)

/** Credential rotation request (HEL-824 design.md Decision 1) -- write-only, dedicated from
 *  `UpdateConnectorRequest` so a rotated secret can never ride along in a general-purpose PATCH
 *  body. HEL-2274: `baseUrl` moves the Connector in the same transaction, so an address and the
 *  credential entered for it are saved together. `expectedBaseUrl` is the stored address the caller saw; given, nothing is
 *  written when it is no longer the stored one. A request names at least one of the two, or it is refused. */
final case class RotateConnectorCredentialRequest(
    credential: String,
    baseUrl: Option[String] = None,
    expectedBaseUrl: Option[String] = None,
    // HEL-595: only for an `oauth2_client_credentials` Connector, whose secret is also for a token URL: the new sign-in settings
    // (kept raw until validated) and the stored token URL the caller saw. A request names at least one of the two.
    clientCredentials: Option[JsValue] = None,
    expectedTokenUrl: Option[String] = None,
    // HEL-2275: the same as `clientCredentials` for an `oauth2_authorization_code` Connector.
    authorizationCode: Option[JsValue] = None
) {
  override def toString: String = "RotateConnectorCredentialRequest(<redacted>)"
}

object ConnectorMeta {
  def fromDomain(connector: Connector, dependentCount: Int): ConnectorMeta =
    ConnectorMeta(
      id             = connector.id.value,
      ownerId        = connector.ownerId.value,
      name           = connector.name,
      kind           = connector.kind,
      baseUrl        = connector.baseUrl,
      config         = StoredJson.parse(connector.config),
      createdAt      = connector.createdAt.toString,
      updatedAt      = connector.updatedAt.toString,
      dependentCount = dependentCount,
      pending        = connector.isPending,
      completedAt    = connector.completedAt.map(_.toString),
      completedBy    = connector.completedBy
    )
}

/** HEL-955 task 4.6a: response shape for both `create_connector`'s completion-URL mint and the
 *  owner re-mint endpoint (`POST /api/connectors/:id/completion-token`) -- the ONLY responses
 *  that ever carry the token secret, never re-readable afterwards (design.md D9). */
final case class CompletionTokenResponse(connectorId: String, token: String, expiresAt: String)

/** HEL-955 task 4.2: completion request body -- token and credential travel together, never in
 *  the query string (design.md D5). */
final case class CompletionRequest(token: String, credential: String) {
  override def toString: String = "CompletionRequest(<redacted>)"
}

/** HEL-1010: `POST /api/connectors/completion/lookup` body -- the completion token travels in the body, never in a
 *  request URI (design.md D5's intent: a query-string credential lands in access logs and `Referer` headers). */
final case class CompletionLookupRequest(token: String) {
  override def toString: String = "CompletionLookupRequest(<redacted>)"
}

/** HEL-955 evaluation-1.md CR4: the completion page's lookup response (HEL-1010: now `POST .../completion/lookup`) -- the pending
 *  Connector's intended auth shape (authType + api-key placement metadata) and, HEL-2274, the origin the credential will be
 *  sent to (`destination`: scheme, host and port; never user info, path or query). Deliberately a
 *  narrow, dedicated type rather than `ConnectorAuthShape` itself -- excludes `defaultHeaders`
 *  (free-form, potentially credential-shaped, HEL-828's own concern) and the server-owned
 *  `implicit` flag, neither of which the completion page needs to render its form. HEL-595 D7: for `oauth2_client_credentials`
 *  `destination` is the token URL's origin, `apiDestination` the base URL's (where the access token goes), and `clientId` says as whom
 *  the secret is sent; the last two are set only for it. HEL-2275: `oauth2_authorization_code` answers those three the same way, with
 *  `authorizationDestination` (the origin the person signs in at) and `redirectAddress` (to register with the provider). */
final case class PendingConnectorAuthShapeResponse(
    authType: String,
    apiKeyName: Option[String],
    apiKeyPlacement: Option[String],
    destination: Option[String] = None,
    clientId: Option[String] = None,
    apiDestination: Option[String] = None,
    authorizationDestination: Option[String] = None,
    redirectAddress: Option[String] = None
)

/** HEL-2275 D2: the address a provider sends a signed-in browser back to. */
final case class RedirectAddressResponse(redirectAddress: String)

/** HEL-2275 D4: where the browser goes to sign in. It carries the state. */
final case class SignInStartResponse(authorizationUrl: String) {
  override def toString: String = "SignInStartResponse(<redacted>)"
}

/** HEL-955 task 5.1: `create_connector`'s credentialed-host request body -- the intended auth
 *  shape (design.md D9: "the auth shape is part of the [re-mint match] key"), never a
 *  credential value -- that arrives later, out-of-band, through the completion endpoint. HEL-595: `clientCredentials` (the
 *  `oauth2_client_credentials` sign-in settings) stays raw until validated, so an unknown key inside it is refused, not dropped. */
final case class CreatePendingConnectorRequest(
    name: String,
    kind: String,
    baseUrl: String,
    authType: String,
    apiKeyName: Option[String] = None,
    apiKeyPlacement: Option[String] = None,
    clientCredentials: Option[JsValue] = None,
    authorizationCode: Option[JsValue] = None
)

object CreatePendingConnectorRequest {
  val Fields: Set[String] =
    Set("name", "kind", "baseUrl", "authType", "apiKeyName", "apiKeyPlacement", "clientCredentials", "authorizationCode")
}

trait ConnectorEntityProtocol extends SprayJsonSupport with DefaultJsonProtocol {
  implicit val connectorSignInStatusFormat: RootJsonFormat[ConnectorSignInStatus] = jsonFormat3(ConnectorSignInStatus.apply)
  implicit val redirectAddressResponseFormat: RootJsonFormat[RedirectAddressResponse] = jsonFormat1(RedirectAddressResponse.apply)
  implicit val signInStartResponseFormat: RootJsonFormat[SignInStartResponse]         = jsonFormat1(SignInStartResponse.apply)
  implicit val connectorMetaFormat: RootJsonFormat[ConnectorMeta]         = jsonFormat13(ConnectorMeta.apply)
  implicit val connectorsResponseFormat: RootJsonFormat[ConnectorsResponse] = jsonFormat1(ConnectorsResponse.apply)
  implicit val connectorSummaryFormat: RootJsonFormat[ConnectorSummary]     = jsonFormat6(ConnectorSummary.apply)
  implicit val createConnectorRequestFormat: RootJsonFormat[CreateConnectorRequest] = jsonFormat5(CreateConnectorRequest.apply)
  implicit val updateConnectorRequestFormat: RootJsonFormat[UpdateConnectorRequest] = jsonFormat3(UpdateConnectorRequest.apply)
  implicit val rotateConnectorCredentialRequestFormat: RootJsonFormat[RotateConnectorCredentialRequest] =
    jsonFormat6(RotateConnectorCredentialRequest.apply)
  implicit val completionTokenResponseFormat: RootJsonFormat[CompletionTokenResponse] = jsonFormat3(CompletionTokenResponse.apply)
  implicit val completionRequestFormat: RootJsonFormat[CompletionRequest]             = jsonFormat2(CompletionRequest.apply)
  implicit val completionLookupRequestFormat: RootJsonFormat[CompletionLookupRequest] = jsonFormat1(CompletionLookupRequest.apply)
  implicit val createPendingConnectorRequestFormat: RootJsonFormat[CreatePendingConnectorRequest] =
    jsonFormat8(CreatePendingConnectorRequest.apply)
  implicit val pendingConnectorAuthShapeResponseFormat: RootJsonFormat[PendingConnectorAuthShapeResponse] =
    jsonFormat8(PendingConnectorAuthShapeResponse.apply)
}
