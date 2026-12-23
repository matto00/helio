package com.helio.testsupport

import com.helio.domain.model.{AuthenticatedUser, DataSource, DataSourceId}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, StoredSchemaRead, StoredSchemaSize}
import org.mockito.Mockito.when

import scala.concurrent.Future

/** HEL-2238: a mocked `DataSourceRepository` answers the three reads a create, proposal or patch-set takes of one stored root: the whole-row read (`findByIdOwned`),
 *  the ownership-only read that takes no column list (`findByIdOwnedWithoutSchema`), and, when Outputs need the list, the SQL precount and the streamed projected read.
 *  One call stubs all of them from the same `ds`, so a spec states the source once and each route reads it through whichever of the reads it now takes. */
object StoredReadStubs {

  def owned(repo: DataSourceRepository, id: DataSourceId, user: AuthenticatedUser, ds: Option[DataSource]): Unit = {
    when(repo.findByIdOwned(id, user)).thenReturn(Future.successful(ds))
    when(repo.findByIdOwnedWithoutSchema(id, user)).thenReturn(Future.successful(ds))
    val size = ds.map(d => StoredSchemaSize(shapeOk = true, d.inferredSchema.size, d.inferredSchema.map(_.name.length.toLong).sum))
    when(repo.storedSchemaSizeOwned(id, user)).thenReturn(Future.successful(size))
    // The precount's own numbers are the read's arguments, so no matcher is needed (a `DataSourceId` is a value class: a matcher for it unboxes null).
    size.foreach { s =>
      when(repo.readStoredSchemaProjectedOwned(id, user, s.columns, s.nameChars)).thenReturn(Future.successful(ds.map(d => StoredSchemaRead.Fields(d.inferredSchema))))
    }
    ()
  }
}
