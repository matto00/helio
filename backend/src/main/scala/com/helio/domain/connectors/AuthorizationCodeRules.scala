package com.helio.domain.connectors

import com.helio.domain.model.DataSourceKind
import spray.json._

import java.net.{URI, URLDecoder}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Locale
import scala.util.Try

/** HEL-2275 D1: what an `oauth2_authorization_code` config must look like. Pure, as [[ClientCredentialsRules]] is. */
object AuthorizationCodeRules {

  val AuthType: String = ConnectorAuthType.OAuth2AuthorizationCode.wire

  private val ConfigKeys = Set("authType", AuthorizationCodeSettings.ConfigKey, "defaultHeaders", "brand", "implicit")
  private val BlockKeys  = Set("authorizationUrl", "tokenUrl", "clientId", "scope", "clientAuth")

  /** Parameters Helio sets on the authorization URL itself, or that could replace the request. */
  val ReservedParameters: Set[String] = Set("response_type", "client_id", "redirect_uri", "scope", "state", "code_challenge",
    "code_challenge_method", "response_mode", "request", "request_uri")

  private lazy val fields = new SignInFieldRules(AuthType, AuthorizationCodeSettings.ConfigKey)

  def isAuthorizationCode(config: JsObject): Boolean = config.fields.get("authType").contains(JsString(AuthType))

  def concerns(config: JsObject): Boolean = isAuthorizationCode(config) || config.fields.contains(AuthorizationCodeSettings.ConfigKey)

  def validate(kind: String, baseUrl: String, config: JsObject, allowedSchemes: Set[String] = ClientCredentialsRules.HttpsOnly)
      : Either[String, (JsObject, AuthorizationCodeSettings)] =
    for {
      _                <- Either.cond(isAuthorizationCode(config), (), s"config.authorizationCode requires config.authType '$AuthType'")
      _                <- Either.cond(kind == DataSourceKind.RestApi, (), s"authType '$AuthType' requires a '${DataSourceKind.RestApi}' connector")
      _                <- fields.unknownKey(config.fields.keys, ConfigKeys, "config.")
      block            <- config.fields.get(AuthorizationCodeSettings.ConfigKey).collect { case o: JsObject => o }
                            .toRight("config.authorizationCode must be an object")
      _                <- fields.unknownKey(block.fields.keys, BlockKeys, "config.authorizationCode.")
      _                <- fields.baseUrl(baseUrl, allowedSchemes)
      authorizationUrl <- fields.url(block, "authorizationUrl", allowedSchemes, queryAllowed = true)
      _                <- noReservedParameter(authorizationUrl)
      tokenUrl         <- fields.url(block, "tokenUrl", allowedSchemes, queryAllowed = false)
      clientId         <- fields.clientId(block)
      scope            <- fields.scope(block)
      auth             <- fields.clientAuth(block)
    } yield {
      val settings = AuthorizationCodeSettings(authorizationUrl, tokenUrl, clientId, scope, auth)
      JsObject(config.fields + (AuthorizationCodeSettings.ConfigKey -> settings.toJson)) -> settings
    }

  /** Names are compared percent-decoded and in any letter case: a provider reads `redirect%5Furi` as `redirect_uri`. */
  private def noReservedParameter(url: String): Either[String, Unit] = {
    val query = Try(new URI(url)).toOption.flatMap(u => Option(u.getRawQuery)).getOrElse("")
    val names = query.split("[&;]").toVector.map(_.takeWhile(_ != '=')).map(n => Try(URLDecoder.decode(n, UTF_8)).getOrElse(n))
    names.find(n => ReservedParameters(n.toLowerCase(Locale.ROOT)))
      .map(n => s"config.authorizationCode.authorizationUrl must not set the parameter '$n'").toLeft(())
  }
}
