package com.helio.domain.connectors

import com.helio.domain.model.DataSourceKind
import spray.json._

/** HEL-595 D1: what an `oauth2_client_credentials` config must look like. The one validator of create, pending create and re-keying. Pure:
 *  the egress check of the URLs is the caller's. A message names a field or a key, never a value. */
object ClientCredentialsRules {

  val AuthType: String = ConnectorAuthType.OAuth2ClientCredentials.wire

  /** Production allows `https` only; a spec passes `http` too, to point at a loopback fake. */
  val HttpsOnly: Set[String] = Set("https")

  private val ConfigKeys = Set("authType", "clientCredentials", "defaultHeaders", "brand", "implicit")
  private val BlockKeys  = Set("tokenUrl", "clientId", "scope", "clientAuth")

  private lazy val fields = new SignInFieldRules(AuthType, "clientCredentials")

  /** `config` with its block normalised, and that block. */
  final case class Validated(config: JsObject, settings: ClientCredentialsSettings)

  def isClientCredentials(config: JsObject): Boolean = config.fields.get("authType").contains(JsString(AuthType))

  /** True when `config` is this object's business: it names the type, or carries the block (which only this type may). */
  def concerns(config: JsObject): Boolean = isClientCredentials(config) || config.fields.contains("clientCredentials")

  def validate(kind: String, baseUrl: String, config: JsObject, allowedSchemes: Set[String] = HttpsOnly): Either[String, Validated] =
    for {
      _        <- Either.cond(isClientCredentials(config), (), s"config.clientCredentials requires config.authType '$AuthType'")
      _        <- Either.cond(kind == DataSourceKind.RestApi, (), s"authType '$AuthType' requires a '${DataSourceKind.RestApi}' connector")
      _        <- fields.unknownKey(config.fields.keys, ConfigKeys, "config.")
      block    <- config.fields.get("clientCredentials").collect { case o: JsObject => o }.toRight("config.clientCredentials must be an object")
      _        <- fields.unknownKey(block.fields.keys, BlockKeys, "config.clientCredentials.")
      _        <- fields.baseUrl(baseUrl, allowedSchemes)
      tokenUrl <- fields.url(block, "tokenUrl", allowedSchemes, queryAllowed = false)
      clientId <- fields.clientId(block)
      scope    <- fields.scope(block)
      auth     <- fields.clientAuth(block)
    } yield {
      val settings = ClientCredentialsSettings(tokenUrl, clientId, scope, auth)
      Validated(JsObject(config.fields + ("clientCredentials" -> settings.toJson)), settings)
    }

  val BaseUrlUserInfo: String = "baseUrl must have no user-info for this authType"

  def hasUserInfo(url: String): Boolean = SignInFieldRules.hasUserInfo(url)
}
