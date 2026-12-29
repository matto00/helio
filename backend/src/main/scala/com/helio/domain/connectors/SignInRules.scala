package com.helio.domain.connectors

import spray.json._

/** HEL-2275: the two sign-in types behind one door, for the writes that treat them alike. */
object SignInRules {

  /** `config` with its block normalised, and that block. */
  final case class Validated(config: JsObject, settings: SignInSettings)

  def concerns(config: JsObject): Boolean = ClientCredentialsRules.concerns(config) || AuthorizationCodeRules.concerns(config)

  def isSignInType(authType: String): Boolean = authType == ClientCredentialsRules.AuthType || authType == AuthorizationCodeRules.AuthType

  /** The named type decides which rules apply; without one, the block the config carries does (and is then refused). */
  def validate(kind: String, baseUrl: String, config: JsObject, allowedSchemes: Set[String] = ClientCredentialsRules.HttpsOnly): Either[String, Validated] = {
    val code = AuthorizationCodeRules.isAuthorizationCode(config) ||
      (!ClientCredentialsRules.isClientCredentials(config) && !config.fields.contains("clientCredentials"))
    if (code) AuthorizationCodeRules.validate(kind, baseUrl, config, allowedSchemes).map { case (c, s) => Validated(c, s) }
    else ClientCredentialsRules.validate(kind, baseUrl, config, allowedSchemes).map(v => Validated(v.config, v.settings))
  }
}
