package com.helio.services.googlesheets

import com.helio.domain.connectors.{ConnectorTokenSource, GoogleSheetsApi}
import com.helio.domain.model.UserId
import org.slf4j.LoggerFactory

import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** HEL-504 D5: adapts the HEL-492 token provider to the domain's [[ConnectorTokenSource]] seam, turning each token error into a curated,
 *  token-free message that reaches the user as the read's error. Only the `google_sheets` provider is served; any other is refused without
 *  asking for a token. Nothing here logs more than an error class. */
final class GoogleSheetsConnectorTokenSource(val provider: GoogleSheetsTokenProvider)(implicit ec: ExecutionContext) extends ConnectorTokenSource {

  private val log = LoggerFactory.getLogger(getClass)

  override def accessTokenFor(owner: UserId, providerName: String): Future[Either[String, String]] =
    if (providerName != GoogleSheetsApi.Provider) Future.successful(Left("This connector's OAuth provider is not supported"))
    else
      provider
        .accessTokenFor(owner)
        .map(_.left.map(GoogleSheetsConnectorTokenSource.message))
        .recover { case NonFatal(e) =>
          log.warn("Google Sheets connector token lookup failed ({})", e.getClass.getName)
          Left(GoogleSheetsConnectorTokenSource.message(GoogleSheetsTokenError.Unavailable))
        }
}

object GoogleSheetsConnectorTokenSource {

  def message(error: GoogleSheetsTokenError): String = error match {
    case GoogleSheetsTokenError.NotConnected            => "Google Sheets is not connected: connect your Google account, then try again"
    case GoogleSheetsTokenError.ReauthorizationRequired => "Google Sheets access was revoked: connect your Google account again"
    case GoogleSheetsTokenError.Unavailable             => "Google Sheets is unavailable right now; try again shortly"
  }
}
