package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, StoredShape, WebhookSource}
import com.helio.api.protocols.sources.WebhookConfigCodec
import slick.jdbc.GetResult
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

/** HEL-606: what a mode switch decided its pricing on; the write refuses if any of it has moved. */
final case class WebhookSwitchMarker(incremental: Boolean, hasState: Boolean, newestPayload: Option[UUID])

/** The stored delivery of a `replace` source that has no price yet, with the source's column list. */
final case class UnpricedDelivery(payloadId: UUID, rows: String, columns: Vector[SchemaField])

final case class PricedDelivery(payloadId: UUID, shape: StoredShape, heapBytes: Long)

/** HEL-606 design D1, D7: creating a source in `incremental` mode and switching a source's mode. */
private[sources] trait DataSourceWebhookModeOps { self: DataSourceRepository =>

  import DataSourceRepository._

  private implicit val marker: GetResult[WebhookSwitchMarker] = GetResult(r =>
    WebhookSwitchMarker(r.nextBoolean(), r.nextBoolean(), r.nextStringOption().map(UUID.fromString)))

  private def markerOf(id: DataSourceId): DBIO[Option[WebhookSwitchMarker]] =
    sql"""SELECT coalesce(ds.config::jsonb ->> 'syncMode' = 'incremental', false),
                 EXISTS (SELECT 1 FROM source_row_state s WHERE s.data_source_id = ds.id),
                 (SELECT p.id::text FROM webhook_payloads p WHERE p.data_source_id = ds.id ORDER BY p.seq DESC LIMIT 1)
          FROM data_sources ds WHERE ds.id = ${id.value}""".as[WebhookSwitchMarker].headOption

  private def emptyState(id: DataSourceId): DBIO[Int] = {
    val shape = WebhookShapeCodec.encode(StoredShape())
    sqlu"INSERT INTO source_row_state (data_source_id, shape) VALUES (${id.value}, $shape::jsonb) ON CONFLICT (data_source_id) DO NOTHING"
  }

  /** A source in `incremental` mode has its state from the start. */
  def insertIncrementalWebhook(source: WebhookSource, user: AuthenticatedUser): Future[WebhookSource] =
    ctx.withUserContext(user.id.value)(
      (table += domainToRow(source)).andThen(emptyState(source.id)).transactionally
    ).map(_ => source)

  def webhookSwitchMarker(user: AuthenticatedUser, id: DataSourceId): Future[Option[WebhookSwitchMarker]] =
    ctx.withUserContext(user.id.value)(markerOf(id))

  def unpricedWebhookDelivery(user: AuthenticatedUser, id: DataSourceId, payloadId: UUID): Future[Option[UnpricedDelivery]] =
    ctx.withUserContext(user.id.value)(
      sql"SELECT rows FROM webhook_payloads WHERE id = ${payloadId.toString}::uuid AND data_source_id = ${id.value}".as[String].headOption
        .zip(table.filter(_.id === id.value).map(_.inferredSchema).result.headOption)
    ).map { case (rows, columns) => rows.map(UnpricedDelivery(payloadId, _, columns.getOrElse(Vector.empty))) }

  /** Writes the mode, the name when `rename` holds one and, on the way to `incremental`, the price and state of the stored delivery, in ONE
   *  transaction under the source lock. `false`, with nothing written, when the source no longer looks as `expected`. */
  def writeWebhookMode(user: AuthenticatedUser, source: WebhookSource, rename: Option[String], expected: WebhookSwitchMarker,
                       priced: Option[PricedDelivery], updatedAt: Instant): Future[Boolean] = {
    val id     = source.id
    val config = WebhookConfigCodec.encode(source.config)
    val target = table.filter(_.id === id.value)
    val write: DBIO[Unit] = for {
      // A name read before the switch is never written back: a rename committed since then stands.
      _ <- rename.fold(target.map(r => (r.config, r.updatedAt)).update((config, updatedAt)))(name =>
             target.map(r => (r.name, r.config, r.updatedAt)).update((name, config, updatedAt)))
      _ <- priced.fold[DBIO[Int]](
             if (source.config.incremental) emptyState(id) else DBIO.successful(0)
           ) { p =>
             val shape = WebhookShapeCodec.encode(p.shape)
             sqlu"UPDATE webhook_payloads SET heap_bytes = ${p.heapBytes} WHERE id = ${p.payloadId.toString}::uuid".andThen(
               sqlu"""INSERT INTO source_row_state (data_source_id, shape) VALUES (${id.value}, $shape::jsonb)
                      ON CONFLICT (data_source_id) DO UPDATE SET shape = EXCLUDED.shape""")
           }
    } yield ()
    ctx.withUserContext(user.id.value)(
      lockSource(id).andThen(markerOf(id)).flatMap { now =>
        if (now.contains(expected)) write.map(_ => true) else DBIO.successful(false)
      }.transactionally
    )
  }
}
