package com.helio.services.sources

import com.helio.services.{ServiceError, SourceReadRefusal}
import com.helio.domain.connectors.{ConnectorResolveContext, ReadOnlySqlGuard, SchemaUnit, SqlConnectorDriver}
import com.helio.api.protocols.sources.{InferredSchemaResponse, RestApiConfigPayload, SqlInferRequest, SqlSourceConfigPayload, TestConnectionResponse}
import com.helio.domain.model._
import spray.json._

import scala.concurrent.Future

private[sources] trait SourceInferTestOps { self: SourceService =>

  def inferSql(request: SqlInferRequest): Future[Either[ServiceError, InferredSchemaResponse]] = {
    SqlSourceConfigPayload.toDomainChecked(request.config).flatMap(c => ReadOnlySqlGuard.check(c.query, c.dialect).flatMap(_ => SqlConnectorDriver.validateConfigShape(c)).map(_ => c)) match {
      case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
      case Right(sqlConfig) =>
        SqlConnectorDriver.inferSchema(sqlConfig, ConnectorResolveContext.Internal, sqlResolveHost, sqlIsBlocked, sqlRowsClaim).map {
          case Left(err)     => Left(SourceReadRefusal.connectorFailure(err))
          case Right(schema) => Right(toInferredSchema(schema))
        }
    }
  }

  /** HEL-822 design.md Decision 1c: a `connectorId`-carrying request resolves the real
   *  Connector, ownership-scoped (`user`, task 2a.1/2a.3) — never persisting anything new. A
   *  bare-`url` request (no `connectorId`) resolves ephemerally instead (task 2a.2) — never a
   *  Connector round-trip, the trap round-2 CR2 flagged (a new `connectors` row on every
   *  "Preview schema" click). */
  def inferRest(payload: RestApiConfigPayload, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, InferredSchemaResponse]] =
    if (payload.auth.isDefined)
      Future.successful(Left(ServiceError.BadRequest("auth is not accepted on a REST source — auth lives on the referenced Connector")))
    else (payload.connectorId, payload.url) match {
      case (Some(_), Some(_)) => Future.successful(Left(ServiceError.BadRequest("provide exactly one of connectorId or url")))
      case (None, None)       => Future.successful(Left(ServiceError.BadRequest("Missing required fields: connectorId or url")))
      case (Some(_), None) =>
        RestApiConfigPayload.toDomain(payload) match {
          case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
          case Right(restConfig) =>
            // HEL-2227 D4: a Sheets connector's request is derived from its parameters first; a refusal (flag off, bad parameter) reads nothing.
            sheetsDerivation.derive(restConfig, user).flatMap {
              case Left(err) => Future.successful(Left(err))
              case Right(derived) =>
                connector.inferSchema(derived, ConnectorResolveContext.Owned(user), unit).map {
                  case Left(err)     => Left(SourceReadRefusal.connectorFailure(err))
                  case Right(schema) => Right(toInferredSchema(schema))
                }
            }
        }
      case (None, Some(_)) =>
        RestEphemeral.from(payload) match {
          case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
          case Right(ephemeral) =>
            // HEL-1013 D9: judged on the payload, before `RestEphemeral.from` dropped the (validated, never followed) pagination.
            val configured = payload.pagination.exists(_ != JsNull)
            connector.inferSchemaEphemeral(ephemeral, unit, Some(user.id)).map {
              case Left(err)     => Left(SourceReadRefusal.connectorFailure(err))
              case Right(schema) => Right(toInferredSchema(if (configured) schema.copy(looksPaged = false) else schema))
            }
        }
    }

  def testSql(request: SqlInferRequest): Future[Either[ServiceError, TestConnectionResponse]] = {
    SqlSourceConfigPayload.toDomainChecked(request.config).flatMap(c => ReadOnlySqlGuard.check(c.query, c.dialect).flatMap(_ => SqlConnectorDriver.validateConfigShape(c)).map(_ => c)) match {
      case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
      case Right(sqlConfig) => ConnectionTest.run(SqlConnectorDriver, sqlConfig, ConnectorResolveContext.Internal, sqlResolveHost, sqlIsBlocked).map(Right(_))
    }
  }

  def testRest(payload: RestApiConfigPayload, user: AuthenticatedUser): Future[Either[ServiceError, TestConnectionResponse]] =
    if (payload.auth.isDefined)
      Future.successful(Left(ServiceError.BadRequest("auth is not accepted on a REST source — auth lives on the referenced Connector")))
    else (payload.connectorId, payload.url) match {
      case (Some(_), Some(_)) => Future.successful(Left(ServiceError.BadRequest("provide exactly one of connectorId or url")))
      case (None, None)       => Future.successful(Left(ServiceError.BadRequest("Missing required fields: connectorId or url")))
      case (Some(_), None) =>
        RestApiConfigPayload.toDomain(payload) match {
          case Left(err)         => Future.successful(Left(ServiceError.BadRequest(err)))
          case Right(restConfig) =>
            sheetsDerivation.derive(restConfig, user).flatMap {
              case Left(err) => Future.successful(Left(err))
              case Right(derived) =>
                ConnectionTest.run(connector, derived, ConnectorResolveContext.Owned(user)).map(r => Right(r.copy(error = r.error.map(ConnectionTest.restUserFacing))))
            }
        }
      case (None, Some(_)) =>
        RestEphemeral.from(payload) match {
          case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
          case Right(ephemeral) =>
            connector.testConnectionEphemeral(ephemeral).map {
              case Right(())  => Right(TestConnectionResponse(ok = true, error = None))
              case Left(err)  => Right(TestConnectionResponse(ok = false, error = Some(ConnectionTest.restUserFacing(err))))
            }
        }
    }
}
