package com.helio.services.sources

import com.helio.domain.connectors.GoogleSheetsApi
import com.helio.domain.model.DataSourceKind
import spray.json._

/** HEL-504 D3: what an `oauth2` Connector must look like, checked on the merged result of a create or an update. A config whose
 *  `authType` is not `oauth2` is not this object's business and always passes. */
object GoogleSheetsConnectorRules {

  def isOAuth2(config: JsObject): Boolean = text(config, "authType").contains("oauth2")

  /** HEL-2216 D4.3: the config names Google Sheets, by its OAuth provider or by its brand (both are `google_sheets`). Checked on a raw or
   *  merged config before anything is stored, to decide whether the Sheets feature flag applies. */
  def isSheets(config: JsObject): Boolean =
    text(config, "oauthProvider").contains(GoogleSheetsApi.Provider) || text(config, "brand").contains(GoogleSheetsApi.Provider)

  def validate(kind: String, baseUrl: String, config: JsObject, hasCredential: Boolean, sheetsBaseUrl: String): Either[String, Unit] =
    if (!isOAuth2(config)) Right(())
    else if (kind != DataSourceKind.RestApi) Left(s"authType 'oauth2' requires a '${DataSourceKind.RestApi}' connector")
    else
      text(config, "oauthProvider") match {
        case None                                      => Left("oauthProvider is required when authType is 'oauth2'")
        case Some(provider) if provider != GoogleSheetsApi.Provider => Left(s"oauthProvider must be '${GoogleSheetsApi.Provider}'")
        case _ if hasCredential                        => Left("credential is not accepted for an oauth2 connector: its token comes from the owner's Google grant")
        case _ if !GoogleSheetsApi.sameBaseUrl(baseUrl, sheetsBaseUrl) => Left(s"baseUrl must be $sheetsBaseUrl for a '${GoogleSheetsApi.Provider}' connector")
        case _                                         => Right(())
      }

  private def text(config: JsObject, key: String): Option[String] = config.fields.get(key).collect { case JsString(s) => s }
}
