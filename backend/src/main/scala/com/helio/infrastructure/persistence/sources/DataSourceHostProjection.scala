package com.helio.infrastructure.persistence.sources

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.DbContext
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** One stored `rest_api` or `sql` source config as text, with nothing else of the row. */
final case class StoredHostConfig(sourceType: String, config: String)

/** HEL-1862 design D4: an unpaged, owner-scoped projection of just `source_type` and `config` for the caller's
 *  `rest_api` and `sql` data sources, so the assistant's host gate can list every saved host. User context
 *  (RLS-honouring) PLUS the explicit `owner_id` predicate, the same scoping as `DataSourceRepository.findAll`, so a
 *  shared source never appears. Deliberately NOT `findAll`, which is capped at one `Page.MaxLimit` page. */
final class DataSourceHostProjection(ctx: DbContext)(implicit ec: ExecutionContext) {

  private val table = TableQuery[DataSourceRepository.DataSourceTable]

  def findHostConfigs(ownerId: UserId): Future[Vector[StoredHostConfig]] = {
    val ownerUuid = UUID.fromString(ownerId.value)
    ctx
      .withUserContext(ownerId.value)(
        table.filter(r => r.ownerId === ownerUuid && r.sourceType.inSet(Seq("rest_api", "sql"))).map(r => (r.sourceType, r.config)).result
      )
      .map(_.map { case (sourceType, config) => StoredHostConfig(sourceType, config) }.toVector)
  }
}
