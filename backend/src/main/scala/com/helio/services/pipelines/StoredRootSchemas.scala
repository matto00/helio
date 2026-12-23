package com.helio.services.pipelines

import com.helio.domain.connectors.{RowsHold, SchemaUnit}
import com.helio.domain.engine.{SchemaField, SchemaReadLimits, SourceReadLimits}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, StoredSchemaRead, StoredSchemaSize}
import com.helio.services.{ServiceError, SourceReadRefusal}

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2238 D2: the one place a create, a proposal dry run or a patch-set dry run reads the stored column lists of the existing roots its Outputs are checked
 *  against. A Sleeper-sized stored list parses to ~390 MiB, above the whole 352 MiB rows pool, so the read is a streamed projection
 *  ([[DataSourceRepository.readStoredSchemaProjectedOwned]]) taken under ONE claim, sized from SQL counts before any list is read:
 *  1. one precount per distinct root (a source named by two roots counts and reads once), summed;
 *  2. a sum above the pool's whole capacity is the too-wide refusal at once;
 *  3. otherwise ONE `RowsHold` makes the step's only waiting acquisition, LAST (after every other wait of the step: the inline roots are already created), so
 *     the request never holds this claim while waiting for another; it does not wait when the request's unit is open (`SchemaUnit.sqlRowsClaim`);
 *  4. each list is read once, one after the other, and the hold is closed exactly once when the step's work `f` ends, on every outcome.
 *  A refusal is the one the route already gives a read limit ([[SourceReadRefusal]]: busy 503, too wide 422). A stored list whose shape the projection cannot
 *  map is read as today, whole and uncharged (it fails as it does today); it adds nothing to the estimate. */
private[services] final class StoredRootSchemas(dataSourceRepo: DataSourceRepository)(implicit ec: ExecutionContext) {

  /** Runs `f` with the stored column list of every id in `ids` (an owned source; `notFound` answers one that is gone). With no id, `f` runs at once and no
   *  claim is taken. The hold is released when `f`'s future completes. */
  def withLists[A](ids: Vector[DataSourceId], user: AuthenticatedUser, unit: SchemaUnit, notFound: DataSourceId => ServiceError)(
      f: Map[DataSourceId, Vector[SchemaField]] => Future[Either[ServiceError, A]]
  ): Future[Either[ServiceError, A]] = {
    val distinct = ids.distinct
    if (distinct.isEmpty) f(Map.empty)
    else
      precount(distinct, user, notFound).flatMap {
        case Left(err)    => Future.successful(Left(err))
        case Right(sizes) => claimAndRead(distinct, sizes, user, unit, notFound)(f)
      }
  }

  private def precount(ids: Vector[DataSourceId], user: AuthenticatedUser, notFound: DataSourceId => ServiceError): Future[Either[ServiceError, Map[DataSourceId, StoredSchemaSize]]] =
    ids.foldLeft(Future.successful[Either[ServiceError, Map[DataSourceId, StoredSchemaSize]]](Right(Map.empty))) { (accF, id) =>
      accF.flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(acc) =>
          dataSourceRepo.storedSchemaSizeOwned(id, user).map {
            case None       => Left(notFound(id))
            case Some(size) => Right(acc + (id -> size))
          }
      }
    }

  private def claimAndRead[A](ids: Vector[DataSourceId], sizes: Map[DataSourceId, StoredSchemaSize], user: AuthenticatedUser, unit: SchemaUnit, notFound: DataSourceId => ServiceError)(
      f: Map[DataSourceId, Vector[SchemaField]] => Future[Either[ServiceError, A]]
  ): Future[Either[ServiceError, A]] = {
    val mapped  = sizes.values.filter(_.shapeOk)
    val columns = mapped.map(_.columns.toLong).sum
    val chars   = mapped.map(_.nameChars).sum
    val claim   = unit.sqlRowsClaim
    // The estimate of the whole step. No list that maps, no claim: every list then falls back to today's read.
    val estimate = if (mapped.isEmpty) 0L else if (columns > Int.MaxValue) Long.MaxValue else SchemaReadLimits.heldBytes(columns.toInt, chars)
    if (estimate > claim.pool.capacity) Future.successful(Left(SourceReadRefusal.connectorFailure(SchemaReadLimits.TooWideMessage)))
    else {
      val hold = new RowsHold(claim.pool, claim.budget())
      val work: Future[Either[ServiceError, A]] =
        (if (estimate == 0L) Future.successful(true) else hold.claim(estimate)).flatMap {
          case false => Future.successful(Left(SourceReadRefusal.connectorFailure(SourceReadLimits.SourceRowsBusyMessage)))
          case true  => readAll(ids, sizes, user, notFound).flatMap {
            case Left(err)    => Future.successful(Left(err))
            case Right(lists) => f(lists)
          }
        }
      // Closed exactly once, whichever way the step ends (a thrown failure too); `close` is idempotent.
      work.transform { r => hold.close(); r }
    }
  }

  private def readAll(ids: Vector[DataSourceId], sizes: Map[DataSourceId, StoredSchemaSize], user: AuthenticatedUser, notFound: DataSourceId => ServiceError): Future[Either[ServiceError, Map[DataSourceId, Vector[SchemaField]]]] =
    ids.foldLeft(Future.successful[Either[ServiceError, Map[DataSourceId, Vector[SchemaField]]]](Right(Map.empty))) { (accF, id) =>
      accF.flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(acc) =>
          val size = sizes(id)
          val read: Future[Either[ServiceError, Vector[SchemaField]]] =
            if (!size.shapeOk) // today's whole read, uncharged: fails in the column mapper exactly as before
              dataSourceRepo.findByIdOwned(id, user).map(_.map(ds => Right(ds.inferredSchema)).getOrElse(Left(notFound(id))))
            else
              dataSourceRepo.readStoredSchemaProjectedOwned(id, user, size.columns, size.nameChars).map {
                case None                                  => Left(notFound(id))
                case Some(StoredSchemaRead.Fields(fields)) => Right(fields)
                case Some(StoredSchemaRead.Grew)           => Left(SourceReadRefusal.connectorFailure(SourceReadLimits.SourceRowsBusyMessage))
              }
          read.map(_.map(fields => acc + (id -> fields)))
      }
    }
}
