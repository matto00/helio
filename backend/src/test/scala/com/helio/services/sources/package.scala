package com.helio.services

import com.helio.api.protocols.sources.{CreateSourceRequest, CreateSourceResponse, InferredSchemaResponse, PatchDataSourceRequest, RestApiConfigPayload, SqlCreateSourceRequest}
import com.helio.domain.model.{AuthenticatedUser, DataSource, DataSourceId}
import com.helio.testsupport.TestSchemaUnits

import scala.concurrent.Future

/** HEL-2215 (specs only): the REQUIRED-parameter entry points of [[com.helio.services.sources.SourceService]] and
 *  [[com.helio.services.sources.SourceConfigEditService]] without their `SchemaUnit`, for the many specs that are not about the unit.
 *  Scala tries these views only when the member itself does not apply, so production code (no such view) still must choose a unit,
 *  and a spec that asserts on the unit passes its own. Each call gets a fresh unit over a private pool (`TestSchemaUnits`). */
package object sources {

  implicit class SourceServiceNoUnit(private val s: SourceService) extends AnyVal {
    def createRest(request: CreateSourceRequest, user: AuthenticatedUser): Future[Either[ServiceError, CreateSourceResponse]] =
      s.createRest(request, user, TestSchemaUnits.unit())
    def createSql(request: SqlCreateSourceRequest, user: AuthenticatedUser): Future[Either[ServiceError, CreateSourceResponse]] =
      s.createSql(request, user, TestSchemaUnits.unit())
    def refresh(sourceId: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
      s.refresh(sourceId, user, TestSchemaUnits.unit())
    def inferRest(payload: RestApiConfigPayload, user: AuthenticatedUser): Future[Either[ServiceError, InferredSchemaResponse]] =
      s.inferRest(payload, user, TestSchemaUnits.unit())
    def dryRunRestSchema(request: CreateSourceRequest, user: AuthenticatedUser, beforeFetch: () => Either[ServiceError, Unit]): Future[Either[ServiceError, SourceService.InlineDryRunSchema]] =
      s.dryRunRestSchema(request, user, TestSchemaUnits.unit(), beforeFetch)
    def dryRunSqlSchema(request: SqlCreateSourceRequest, user: AuthenticatedUser, beforeFetch: () => Either[ServiceError, Unit]): Future[Either[ServiceError, SourceService.InlineDryRunSchema]] =
      s.dryRunSqlSchema(request, user, TestSchemaUnits.unit(), beforeFetch)
  }

  implicit class SourceConfigEditServiceNoUnit(private val s: SourceConfigEditService) extends AnyVal {
    def patch(id: DataSourceId, req: PatchDataSourceRequest, user: AuthenticatedUser): Future[Either[ServiceError, CreateSourceResponse]] =
      s.patch(id, req, user, TestSchemaUnits.unit())
  }
}
