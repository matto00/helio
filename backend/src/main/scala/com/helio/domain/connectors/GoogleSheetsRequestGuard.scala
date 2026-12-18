package com.helio.domain.connectors

import com.helio.domain.model.{Connector, RestApiConfig}

/** HEL-504: the Sheets API facts the domain needs. */
object GoogleSheetsApi {
  val BaseUrl: String  = "https://sheets.googleapis.com/v4"
  val Provider: String = "google_sheets"

  /** Two base URLs are the same pinned URL when they differ at most by trailing slashes. */
  def sameBaseUrl(a: String, b: String): Boolean = a.trim.stripSuffix("/") == b.trim.stripSuffix("/")
}

/** HEL-504 D7: a request for an `oauth2` Connector is a body-less, un-paged `GET` to the pinned Sheets base URL, whatever the stored
 *  source says. Pure; run before the token is read (`RestConnectorResolver.credentialFor`) and again when the request is composed
 *  (`RestRequestComposer.composeRequest`), so a caller that skips the resolver is still held to it. A connector that is not `oauth2` passes. */
object GoogleSheetsRequestGuard {

  def check(connector: Connector, config: RestApiConfig, sheetsBaseUrl: String): Either[String, Unit] = {
    val shape = ConnectorAuthShape.parse(connector.config)
    if (shape.authType != "oauth2") Right(())
    else if (!shape.oauthProvider.contains(GoogleSheetsApi.Provider)) Left("This connector's OAuth provider is not supported")
    else if (!GoogleSheetsApi.sameBaseUrl(connector.baseUrl, sheetsBaseUrl)) Left("A Google Sheets connector may only read from the Google Sheets API")
    else if (!config.method.equalsIgnoreCase("GET")) Left("Google Sheets sources are read-only: only GET requests are allowed")
    else if (config.body.isDefined) Left("Google Sheets sources are read-only: a request body is not allowed")
    else if (config.pagination.isDefined) Left("Google Sheets sources do not support pagination")
    else Right(())
  }
}
