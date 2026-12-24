package com.helio.testsupport

import com.helio.domain.model.{AuthenticatedUser, DataSource, DataSourceId}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope, StoredSchemaRead, StoredSchemaSize}
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.when
import org.mockito.invocation.InvocationOnMock

import scala.collection.mutable
import scala.concurrent.Future

/** HEL-2238, HEL-2239: a mocked `DataSourceRepository` answers the three reads a step takes of one stored source: the row read (`findByIdOwned`, which
 *  carries no column list), and, when the step needs the list, the SQL precount and the streamed projected read. One call stubs all of them from the same
 *  `ds`, so a spec states the source once. The two set-based reads answer from every source registered on that mock. */
object StoredReadStubs {

  private val registered = new mutable.WeakHashMap[DataSourceRepository, Map[DataSourceId, Option[DataSource]]]

  def owned(repo: DataSourceRepository, id: DataSourceId, user: AuthenticatedUser, ds: Option[DataSource]): Unit = registered.synchronized {
    registered.update(repo, registered.getOrElse(repo, Map.empty[DataSourceId, Option[DataSource]]).updated(id, ds))
    when(repo.findByIdOwned(id, user)).thenReturn(Future.successful(ds))
    def sources: Map[DataSourceId, DataSource] = registered.synchronized(registered(repo).collect { case (k, Some(v)) => k -> v })
    when(repo.storedSchemaSizes(any[Set[DataSourceId]](), any[SchemaScope]())).thenAnswer { (call: InvocationOnMock) =>
      val ids = call.getArgument[Set[DataSourceId]](0)
      Future.successful(sources.collect { case (k, v) if ids(k) => k -> StoredSchemaSize(shapeOk = true, v.inferredSchema.size, v.inferredSchema.map(_.name.length.toLong).sum) })
    }
    when(repo.readStoredSchemas(any[SchemaScope](), any[Map[DataSourceId, StoredSchemaSize]]())).thenAnswer { (call: InvocationOnMock) =>
      val limits = call.getArgument[Map[DataSourceId, StoredSchemaSize]](1)
      Future.successful(StoredSchemaRead.Lists(sources.collect { case (k, v) if limits.contains(k) => k -> v.inferredSchema }))
    }
    ()
  }
}
