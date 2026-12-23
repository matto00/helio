package com.helio.services.sources

import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{AuthenticatedUser, Connector, ConnectorId, RestApiConfig}
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.ServiceError
import com.helio.services.auth.AuthRefusal
import com.helio.services.features.FeatureGate

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-2227 D1: the ONE place a Google Sheets source's request is derived from its `parameters` (HEL-504 D8), for every path that writes a Sheets
 *  source or reads a client-supplied config: create, the inline-root create and dry run, proposal apply, the config edit, infer, test and
 *  analyze-proposal. [[GoogleSheetsSourceConfig.normalize]] is called from here and nowhere else.
 *
 *  Order, fixed: an owner-scoped connector lookup, the googleSheets flag (HEL-2216 D4.4) for a Sheets connector, then `normalize`. A refused flag
 *  therefore never derives, writes or reads anything. A config on any other connector, or on a connector that is not found, passes through.
 *
 *  `connectorRepo` may be null in a test wiring; a config carrying a `connectorId` then fails CLOSED with the curated 400 (the server cannot tell a
 *  Sheets connector from plain REST), never passing through underived. Production always wires the repository. */
final class SheetsRequestDerivation(connectorRepo: ConnectorRepository, featureGate: FeatureGate)(implicit ec: ExecutionContext) {

  /** The owner's connector for `config`, or `Left` when no repository is wired. */
  def lookup(config: RestApiConfig, user: AuthenticatedUser): Future[Either[ServiceError, Option[Connector]]] =
    if (connectorRepo == null) Future.successful(Left(SheetsRequestDerivation.NoRepository))
    // An id that is not a UUID names no connector: the repository would throw on it, and a client-supplied id (infer, test, analyze) must not be a 500.
    // Nothing is derived then; the read that follows reports the missing connector exactly as it did before.
    else if (Try(UUID.fromString(config.connectorId)).isFailure) Future.successful(Right(None))
    else connectorRepo.findByIdOwned(ConnectorId(config.connectorId), user).map(Right(_))

  /** `Right(())` when the googleSheets flag is on for `user`, else the 403 FEATURE_OFF refusal. */
  def requireFlag(user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    featureGate.require(FeatureFlags.GoogleSheets, user.id, AuthRefusal.GoogleSheetsOff)

  /** `config` with its request derived from its parameters (a 400 naming the bad one on failure). */
  def deriveFor(config: RestApiConfig, connector: Connector): Either[ServiceError, RestApiConfig] =
    GoogleSheetsSourceConfig.normalize(config, connector).left.map(ServiceError.BadRequest(_))

  /** Lookup, flag, derive. */
  def derive(config: RestApiConfig, user: AuthenticatedUser): Future[Either[ServiceError, RestApiConfig]] =
    lookup(config, user).flatMap {
      case Left(err)                                                      => Future.successful(Left(err))
      case Right(Some(c)) if GoogleSheetsSourceConfig.isSheetsConnector(c) =>
        requireFlag(user).map {
          case Left(refusal) => Left(refusal)
          case Right(())     => deriveFor(config, c)
        }
      case Right(_) => Future.successful(Right(config))
    }
}

object SheetsRequestDerivation {
  /** The curated message `SourceService.checkConnectorKind` gives for the same missing wiring. */
  val NoRepository: ServiceError = ServiceError.BadRequest("REST sources require a Connector; the Connector service is unavailable")
}
