package com.helio.domain.connectors

import spray.json._

/** HEL-2275 D1: the sign-in settings of an `oauth2_authorization_code` Connector, stored as `config.authorizationCode`. The client secret
 *  is never here: it is the Connector's encrypted credential. */
final case class AuthorizationCodeSettings(authorizationUrl: String, tokenUrl: String, clientId: String, scope: Option[String], clientAuth: String)
    extends SignInSettings {

  def authType: String  = AuthorizationCodeRules.AuthType
  def configKey: String = AuthorizationCodeSettings.ConfigKey
  def addresses: Vector[String] = Vector(authorizationUrl, tokenUrl)

  def toJson: JsObject = JsObject(
    Map[String, JsValue]("authorizationUrl" -> JsString(authorizationUrl), "tokenUrl" -> JsString(tokenUrl), "clientId" -> JsString(clientId),
      "clientAuth" -> JsString(clientAuth)) ++ scope.map("scope" -> JsString(_))
  )
}

object AuthorizationCodeSettings {

  val ConfigKey = "authorizationCode"

  /** A stored block, read without the write-time rules; `None` when it is incomplete. */
  def fromStored(value: JsValue): Option[AuthorizationCodeSettings] =
    for {
      base <- ClientCredentialsSettings.fromStored(value)
      url  <- value.asJsObject.fields.get("authorizationUrl").collect { case JsString(s) if s.nonEmpty => s }
    } yield AuthorizationCodeSettings(url, base.tokenUrl, base.clientId, base.scope, base.clientAuth)
}
