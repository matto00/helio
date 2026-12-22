package com.helio.domain.connectors

import spray.json._

/** HEL-2228: which auth kinds read a Connector's stored secret, and when an update stops using it. */
object ConnectorCredentialUse {

  /** `bearer` and `api_key` send the stored secret; `none` and `oauth2` (token from the owner's grant) never do. */
  def usesStoredSecret(authType: String): Boolean =
    authType == ConnectorAuthType.Bearer.wire || authType == ConnectorAuthType.ApiKey.wire

  /** True when an update retires the stored secret: the STORED config's auth kind uses it AND the new config names, explicitly, an
   *  auth kind that does not (`authType` present and exactly `none` or `oauth2`). A missing key or any other value keeps the secret,
   *  because a retire cannot be undone and PATCH does not validate `authType`. */
  def retiresSecret(storedConfig: String, newConfig: JsObject): Boolean =
    usesStoredSecret(ConnectorAuthShape.parse(storedConfig).authType) && (newConfig.fields.get("authType") match {
      case Some(JsString(t)) => t == ConnectorAuthType.NoAuth.wire || t == ConnectorAuthType.OAuth2.wire
      case _                 => false
    })
}
