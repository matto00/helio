package com.helio.services.sources

import com.helio.domain.connectors.{ConnectorAuthShape, GoogleSheetsApi}
import com.helio.domain.model.{Connector, QueryParams, RestApiConfig, RowShape}
import org.apache.pekko.http.scaladsl.model.Uri

/** HEL-504 D8: derives the whole request of a Sheets source from `parameters` `spreadsheetId`, `tab` and `range`, so a client can never aim a
 *  Sheets source anywhere else. Called only from [[SheetsRequestDerivation]] (HEL-2227), which every write and client-config read of a source
 *  whose connector is the Sheets one goes through; a config on any other connector passes through untouched. The derived values are literal text, not templates: a `{{` in a tab is percent-encoded. */
object GoogleSheetsSourceConfig {

  private val SpreadsheetId = "^[A-Za-z0-9_-]+$".r
  private val MaxTextLength = 200

  /** The Sheets connector shape: `oauth2` with the `google_sheets` provider. */
  def isSheetsConnector(connector: Connector): Boolean = {
    val shape = ConnectorAuthShape.parse(connector.config)
    shape.authType == "oauth2" && shape.oauthProvider.contains(GoogleSheetsApi.Provider)
  }

  def normalize(config: RestApiConfig, connector: Connector): Either[String, RestApiConfig] =
    if (!isSheetsConnector(connector)) Right(config)
    else
      for {
        id    <- spreadsheetId(config.parameters.get("spreadsheetId"))
        tab   <- text("tab", config.parameters.get("tab"))
        range <- text("range", config.parameters.get("range")).map(_.trim)
      } yield {
        val a1       = s"'${tab.replace("'", "''")}'!$range"
        val endpoint = Uri.Path.Empty / "spreadsheets" / id / "values" / a1
        config.copy(
          endpoint     = endpoint.toString,
          method       = "GET",
          queryParams  = QueryParams(Vector("majorDimension" -> "ROWS", "valueRenderOption" -> "UNFORMATTED_VALUE", "dateTimeRenderOption" -> "FORMATTED_STRING")),
          body         = None,
          bodyContentType = None,
          rootSelector = Some("values"),
          rowShape     = Some(RowShape.HeaderRow),
          pagination   = None,
          rateLimit    = None
        )
      }

  private def spreadsheetId(raw: Option[String]): Either[String, String] =
    raw.map(_.trim).filter(_.nonEmpty) match {
      case None                                    => Left("spreadsheetId is required")
      case Some(id) if SpreadsheetId.matches(id)   => Right(id)
      case Some(_)                                 => Left("spreadsheetId may contain only letters, digits, '-' and '_'")
    }

  private def text(name: String, raw: Option[String]): Either[String, String] =
    raw.filter(_.trim.nonEmpty) match {
      case None                                       => Left(s"$name is required")
      case Some(value) if value.length > MaxTextLength => Left(s"$name must be at most $MaxTextLength characters")
      case Some(value)                                => Right(value)
    }
}
