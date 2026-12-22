package com.helio.domain.connectors

import spray.json._

/** HEL-2228: when an update names an auth kind that stores no secret. */
object ConnectorCredentialUse {

  /** True when the new config names, explicitly, an auth kind that uses no stored secret: `authType` present and exactly `none` or
   *  `oauth2`. A missing key or any other value is false, because the update cannot be undone and PATCH does not validate `authType`.
   *
   *  Whether a secret is actually bound is NOT decided from the stored `authType`: create accepts a non-empty credential under a missing,
   *  `none` or unknown kind, so the stored kind does not say. The repository decides that on the locked row (`ConnectorCredentialRetirement`). */
  def namesSecretFreeKind(newConfig: JsObject): Boolean =
    newConfig.fields.get("authType") match {
      case Some(JsString(t)) => t == ConnectorAuthType.NoAuth.wire || t == ConnectorAuthType.OAuth2.wire
      case _                 => false
    }
}
