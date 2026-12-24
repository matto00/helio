package com.helio.testsupport

import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{DataSource, DataSourceColumns, DataSourceId}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2239 D1: a source read back from storage carries no column list. A spec that asserts on the stored list reads it here: the whole column through the
 *  repository's own mapper, so the assertion sees exactly what a whole-row read used to. */
object StoredColumns {

  def of(repo: DataSourceRepository, id: DataSourceId)(implicit ec: ExecutionContext): Future[Vector[SchemaField]] =
    repo.readStoredSchemaColumn(id, SchemaScope.Internal).map(_.getOrElse(Vector.empty))

  /** `source` with its stored column list attached. */
  def attach(repo: DataSourceRepository, source: Option[DataSource])(implicit ec: ExecutionContext): Future[Option[DataSource]] =
    source match {
      case None     => Future.successful(None)
      case Some(ds) => of(repo, ds.id).map(columns => Some(DataSourceColumns.attach(ds, columns)))
    }
}
