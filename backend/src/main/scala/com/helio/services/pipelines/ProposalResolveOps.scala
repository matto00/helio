package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.{PipelineProposalSource, ProposalRestApiConfig}
import com.helio.api.protocols.sources.{CreateSourceRequest, CreateSourceResponse, DataSourceResponse, SqlCreateSourceRequest, StaticDataSourceRequest}
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, DataSourceKind}

import scala.concurrent.Future

private[pipelines] trait ProposalResolveOps { this: PipelineProposalService =>

  import PipelineProposalService._

  /** Resolves EVERY root before any step is created (task 3.2/3.3). A serial
   *  fold, left to right: on the first failure, every root already resolved
   *  in THIS call is rolled back (its inline source deleted) before the
   *  error is returned — an existing-sourceId root contributes nothing to
   *  roll back. */
  private[pipelines] def resolveAllRoots(
      roots: Vector[PipelineProposalSource],
      user: AuthenticatedUser,
      unit: SchemaUnit
  ): Future[Either[ServiceError, Vector[ResolvedSource]]] =
    roots.zipWithIndex.foldLeft(Future.successful[Either[ServiceError, Vector[ResolvedSource]]](Right(Vector.empty))) {
      case (acc, (root, idx)) =>
        acc.flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(resolvedSoFar) =>
            resolveSource(root, idx, user, unit).flatMap {
              case Left(err) =>
                Future.sequence(resolvedSoFar.map(rollbackSourceOnly(_, user))).map(_ => Left(err))
              case Right(resolved) => Future.successful(Right(resolvedSoFar :+ resolved))
            }
        }
    }

  private def resolveSource(
      source: PipelineProposalSource,
      idx: Int,
      user: AuthenticatedUser,
      unit: SchemaUnit
  ): Future[Either[ServiceError, ResolvedSource]] = {
    val address = PipelineService.rootAddress(idx)
    // HEL-1073 design.md Decision 2: canonicalize before matching so a "static" inline
    // type resolves the same branch as "dataset".
    (source.sourceId, source.`type`.map(DataSourceKind.canonicalize)) match {
      case (Some(sourceId), _) =>
        resolveExistingSource(sourceId, source.clientId, address, user)
      case (None, Some(DataSourceKind.Csv)) =>
        // D3: schema-valid but apply-time-rejected — no bytes channel exists
        // in a JSON proposal for `DataSourceService.createCsv`'s upload path.
        Future.successful(Left(inlineCsvRejection(address)))
      case (None, Some(DataSourceKind.Sql))      => resolveSqlSource(source, address, user, unit)
      case (None, Some(DataSourceKind.RestApi))  => resolveRestSource(source, address, user, unit)
      case (None, Some(DataSourceKind.Dataset))  => resolveStaticSource(source, address, user)
      case _ =>
        // Unreachable: validateStructure already rejected every other shape.
        Future.successful(Left(ServiceError.BadRequest(s"$address: sourceId or inline type is required")))
    }
  }

  private def resolveExistingSource(sourceId: String, clientId: Option[String], address: String, user: AuthenticatedUser): Future[Either[ServiceError, ResolvedSource]] =
    // HEL-2238 D1: only the id and kind are used, so the stored column list is not read.
    dataSourceRepo.findByIdOwned(DataSourceId(sourceId), user).map {
      case None => Left(ServiceError.NotFound(s"$address: data source not found"))
      case Some(ds) =>
        Right(ResolvedSource(ds.id, responseForClient = None, createdByThisCall = false, kind = ds.kind, clientId = clientId))
    }

  private def resolveSqlSource(source: PipelineProposalSource, address: String, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, ResolvedSource]] =
    source.sqlConfig match {
      case None => Future.successful(Left(ServiceError.BadRequest(s"$address.config is required for an inline source")))
      case Some(cfg) =>
        sourceService.createSqlWritten(SqlCreateSourceRequest(inlineName(source), DataSourceKind.Sql, cfg), user, unit).flatMap {
          case Left(err)      => Future.successful(Left(err))
          case Right(created) => handleInlineCreated(created.response, DataSourceKind.Sql, source.clientId, written = created.written)
        }
    }

  private def resolveRestSource(source: PipelineProposalSource, address: String, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, ResolvedSource]] =
    source.restConfig match {
      case None => Future.successful(Left(ServiceError.BadRequest(s"$address.config is required for an inline source")))
      case Some(cfg) =>
        sourceService
          .createRestWritten(
            CreateSourceRequest(inlineName(source), DataSourceKind.RestApi, ProposalRestApiConfig.toRestApiConfigPayload(cfg), fieldOverrides = None),
            user,
            unit
          )
          .flatMap {
            case Left(err)      => Future.successful(Left(err))
            case Right(created) => handleInlineCreated(created.response, DataSourceKind.RestApi, source.clientId, implicitConnector = cfg.url.isDefined && cfg.connectorId.isEmpty, written = created.written)
          }
    }

  private def resolveStaticSource(source: PipelineProposalSource, address: String, user: AuthenticatedUser): Future[Either[ServiceError, ResolvedSource]] =
    source.staticConfig match {
      case None => Future.successful(Left(ServiceError.BadRequest(s"$address.config is required for an inline source")))
      case Some(cfg) =>
        dataSourceService
          .createStatic(StaticDataSourceRequest(inlineName(source), DataSourceKind.Dataset, cfg.columns, cfg.rows), user)
          .flatMap {
            case Left(err) => Future.successful(Left(err))
            case Right(ds) =>
              // HEL-904: no companion DataType to capture anymore — the inferred schema
              // lives on the source row itself, deleted automatically alongside it.
              Future.successful(Right(ResolvedSource(
                ds.id,
                responseForClient = Some(DataSourceResponse.fromDomain(ds, ds.inferredSchema)),
                createdByThisCall = true,
                kind              = DataSourceKind.Dataset,
                clientId          = source.clientId,
                writtenSchema     = Some(ds.inferredSchema)
              )))
          }
    }

  /** Shared `rest_api`/`sql` post-create handling (design.md D1): a
   *  `fetchError` means schema inference failed and no inferred schema was
   *  ever populated for this source — the source is KEPT (not deleted) and
   *  the connector's curated message is threaded onto `ResolvedSource.fetchError`
   *  so `createPipeline` can surface it as a `blocked` run's `blockedReason`
   *  instead of aborting the whole apply. */
  private def handleInlineCreated(csr: CreateSourceResponse, kind: String, clientId: Option[String], implicitConnector: Boolean = false, written: Option[Vector[SchemaField]] = None): Future[Either[ServiceError, ResolvedSource]] = {
    val sourceId = DataSourceId(csr.source.id)
    Future.successful(Right(ResolvedSource(
      sourceId,
      responseForClient = Some(csr.source),
      createdByThisCall = true,
      kind              = kind,
      fetchError        = csr.fetchError,
      clientId          = clientId,
      implicitConnector = implicitConnector,
      writtenSchema     = written
    )))
  }

  private[pipelines] def inlineName(source: PipelineProposalSource): String =
    source.name.getOrElse("").trim
}
