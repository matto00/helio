package com.helio.services.sources

import com.helio.services.ServiceError
import com.helio.domain.engine.{DatasetSchemaMigration, RequestNameLimits}
import com.helio.api.protocols.sources.{DatasetFieldResponse, DatasetSchemaResponse, DatasetSchemaUpdateResponse, FieldAggregateResponse, SchemaFieldRejection, SchemaUpdateConflictResponse, UpdateDatasetSchemaRequest}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import SourceConfigParsing._
import spray.json._

import java.time.Instant
import java.time.temporal.ChronoUnit
import scala.concurrent.Future
import scala.util.Try

private[sources] trait DataSourceRowReadOps { self: DataSourceService =>

  /** HEL-1121 design.md D6: precedence -- (1) a malformed `cursor`/`limit` query parameter is
   *  `400`, before any DB call; (2) the ACL-scoped source lookup (`findByIdOwned`, same as every
   *  other row route) is `404`; (3) the `dataset`-kind check is `400`; (4) success. `limit` is
   *  clamped to `Page.MaxLimit` (never rejected above the ceiling) and defaults to
   *  `Page.Default.limit` when absent (D3); a non-numeric, negative, or exactly-zero `limit` is
   *  rejected outright (D3: a `limit` of `0` would return zero rows per page while still
   *  reporting `nextCursor`/`total`, an infinite-loop trap). `cursor`, if present, must be a
   *  non-negative integer -- `0` is a valid `seq` value, not a sentinel for "unset" (D2 CR1). */
  def listRows(
      id:        DataSourceId,
      cursorRaw: Option[String],
      limitRaw:  Option[String],
      user:      AuthenticatedUser
  ): Future[Either[ServiceError, RowListResult]] =
    parseCursor(cursorRaw) match {
      case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
      case Right(cursor) =>
        parseLimit(limitRaw) match {
          case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
          case Right(limit) =>
            dataSourceRepo.findByIdOwned(id, user).flatMap {
              case None                   => Future.successful(Left(ServiceError.NotFound("Data source not found")))
              case Some(_: DatasetSource) =>
                dataSourceRepo.listRows(id, cursor, limit, user).map {
                  case None       => Left(ServiceError.NotFound("Data source not found"))
                  case Some(page) => Right(RowListResult.fromRepositoryPage(page))
                }
              case Some(_) => Future.successful(Left(ServiceError.BadRequest("row listing is only supported for dataset sources")))
            }
        }
    }

  /** HEL-1122 design.md Decision 1: 404 via `findByIdOwned` (not found/not owned, same ACL
   *  convention as every other row route), 400 naming the actual kind for a non-`dataset`-kind
   *  source, 200 with the declared field list otherwise. */
  def getDatasetSchema(id: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, DatasetSchemaResponse]] =
    dataSourceRepo.findByIdOwned(id, user).flatMap {
      case None                   => Future.successful(Left(ServiceError.NotFound("Data source not found")))
      case Some(_: DatasetSource) =>
        dataSourceRepo.getDeclaredSchema(id, user).map {
          case None             => Left(ServiceError.NotFound("Data source not found"))
          case Some(declaration) => Right(DatasetSchemaResponse(declaration.map(DatasetFieldResponse.fromDomain)))
        }
      case Some(ds) => Future.successful(Left(ServiceError.BadRequest(s"declared schema is only available for dataset sources (this source is '${ds.kind}')")))
    }

  /** HEL-1095 design.md D2/D3/D4, `dataset-field-aggregate` spec.md: `GET
   *  /api/data-sources/:id/rows/aggregate`. Same ACL/error-ordering convention as
   *  `getDatasetSchema` above -- `findByIdOwned` 404, `400` for a non-`dataset`-kind source --
   *  plus two aggregate-specific `400`s: `op` unsupported (checked first -- no DB call needed to
   *  reject it) and `field` either undeclared or declared non-numeric (checked against the SAME
   *  declaration read `getDatasetSchema` uses, via `getDeclaredSchema`, so the two routes can
   *  never disagree about what's declared). The field's resolved POSITIONAL INDEX -- not its name
   *  -- is what `DataSourceRepository.aggregateField` actually needs (design.md Risks: the
   *  positional `dataset_rows.data` array). */
  def getFieldAggregate(
      id:    DataSourceId,
      field: String,
      op:    String,
      user:  AuthenticatedUser
  ): Future[Either[ServiceError, FieldAggregateResponse]] =
    if (op != "sum")
      Future.successful(Left(ServiceError.BadRequest(s"unsupported aggregate operation: '$op'")))
    else
      dataSourceRepo.findByIdOwned(id, user).flatMap {
        case None                   => Future.successful(Left(ServiceError.NotFound("Data source not found")))
        case Some(_: DatasetSource) =>
          dataSourceRepo.getDeclaredSchema(id, user).flatMap {
            case None => Future.successful(Left(ServiceError.NotFound("Data source not found")))
            case Some(declaration) =>
              declaration.indexWhere(_.name == field) match {
                case -1 =>
                  Future.successful(Left(ServiceError.BadRequest(s"field '$field' is not declared on this dataset")))
                case idx if declaration(idx).fieldType != DataFieldType.IntegerType && declaration(idx).fieldType != DataFieldType.FloatType =>
                  Future.successful(Left(ServiceError.BadRequest(s"field '$field' is not numeric and cannot be aggregated")))
                case idx =>
                  dataSourceRepo.aggregateField(id, idx, user).map(value => Right(FieldAggregateResponse(field, op, value)))
              }
          }
        case Some(ds) => Future.successful(Left(ServiceError.BadRequest(s"aggregation is only supported for dataset sources (this source is '${ds.kind}')")))
      }

  /** HEL-1124 design.md Decision 1/6: ACL via `findByIdOwned` (HEL-1002 404 shape, same as every
   *  sibling route), `400` for a non-`dataset`-kind source, delegates the actual
   *  migration/classification to `DataSourceRepository.updateDatasetSchema`, and maps its result
   *  to `200`/`400`(structural)/`409`(data-integrity). */
  def updateDatasetSchema(
      id:   DataSourceId,
      req:  UpdateDatasetSchemaRequest,
      user: AuthenticatedUser
  ): Future[Either[DataSourceSchemaUpdateError, DatasetSchemaUpdateResponse]] =
    // HEL-2221: the request-only name check first, like `validateUpdate`, before the migration builds a hashed map of the names.
    if (RequestNameLimits.problem(req.fields.flatMap(f => f.name +: f.previousName.toVector)).isDefined)
      Future.successful(Left(DataSourceSchemaUpdateError.plain(ServiceError.BadRequest(RequestNameLimits.Message))))
    else dataSourceRepo.findByIdOwned(id, user).flatMap {
      case None => Future.successful(Left(DataSourceSchemaUpdateError.plain(ServiceError.NotFound("Data source not found"))))
      case Some(_: DatasetSource) =>
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        dataSourceRepo.updateDatasetSchema(id, req.fields, req.confirmDrop, now, user).map {
          case None => Left(DataSourceSchemaUpdateError.plain(ServiceError.NotFound("Data source not found")))
          case Some(Left(DatasetSchemaMigration.SchemaUpdateRejection.Structural(messages))) =>
            Left(DataSourceSchemaUpdateError.plain(ServiceError.BadRequest(messages.mkString("; "))))
          case Some(Left(DatasetSchemaMigration.SchemaUpdateRejection.DataIntegrity(rejectedFields))) =>
            val body = SchemaUpdateConflictResponse(
              rejectedFields = rejectedFields.map(r => SchemaFieldRejection(r.name, r.reason)),
              message        = rejectedFields.map(r => s"${r.name}: ${r.reason}").mkString("; ")
            )
            Left(DataSourceSchemaUpdateError.conflict(body))
          case Some(Right(migration)) =>
            audit("data_source.schema.update", Some(id.value), user)
            Right(DatasetSchemaUpdateResponse(migration.newDeclaration.map(DatasetFieldResponse.fromDomain), migration.rowsMigrated))
        }
      case Some(_) =>
        Future.successful(Left(DataSourceSchemaUpdateError.plain(ServiceError.BadRequest("declared schema updates are only supported for dataset sources"))))
    }

  private def parseCursor(raw: Option[String]): Either[String, Option[Long]] = raw match {
    case None => Right(None)
    case Some(s) =>
      Try(s.toLong).toOption match {
        case Some(v) if v >= 0 => Right(Some(v))
        case _                 => Left(s"cursor must be a non-negative integer: '$s'")
      }
  }

  private def parseLimit(raw: Option[String]): Either[String, Int] = raw match {
    case None => Right(Page.Default.limit)
    case Some(s) =>
      Try(s.toInt).toOption match {
        case Some(v) if v > 0 => Right(math.min(v, Page.MaxLimit))
        case _                => Left(s"limit must be a positive integer: '$s'")
      }
  }

  /** Parses a request-supplied `updatedAt` value with the same `Instant.parse` convention every
   *  row-write response's `updatedAt` field round-trips through (design.md D4) -- `None` on any
   *  parse failure, mapped by callers to `400` before any DB call (D6 step 1). */
  private[sources] def parseInstant(raw: String): Option[Instant] =
    Try(Instant.parse(raw)).toOption
}
