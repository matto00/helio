package com.helio.services.sources

import com.helio.domain.connectors.WeightedReadPool
import com.helio.domain.engine.{ColumnMerge, InProcessPipelineEngine, SchemaField, SourceReadLimits}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, StorableJson, StoredShape, WebhookSource}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, PricedDelivery, WebhookSwitchMarker}
import com.helio.services.{ServiceError, SourceReadRefusal}
import org.slf4j.LoggerFactory

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}

/** HEL-606 design D7, D11: switches a webhook source's mode. The switch changes no rows, columns or counts. On the way to `incremental`, a
 *  delivery stored without a price is priced first, under the claim a read of it takes, and the write is refused if the source moved in the
 *  meantime, so an `incremental` source never holds an unpriced row. */
final class WebhookSyncModeSwitch(
    dataSourceRepo: DataSourceRepository,
    rowsPool: WeightedReadPool,
    // Between the pricing and the write; only a spec of a change in between injects one.
    beforeModeWrite: DataSourceId => Unit = _ => ()
)(implicit ec: ExecutionContext) {

  import WebhookSyncModeSwitch._

  private val log    = LoggerFactory.getLogger(classOf[WebhookSyncModeSwitch])
  // Only prices stored text, which touches no file system or connector.
  private val engine = new InProcessPipelineEngine(fileSystem = null, rowsPoolOverride = rowsPool)

  /** `source` carries the new mode; `rename` the name the request holds, if it holds one. */
  def write(source: WebhookSource, rename: Option[String], user: AuthenticatedUser, now: Instant): Future[Either[ServiceError, Unit]] =
    attempt(source, rename, user, now, 1)

  private def attempt(source: WebhookSource, rename: Option[String], user: AuthenticatedUser, now: Instant, tries: Int)
      : Future[Either[ServiceError, Unit]] =
    dataSourceRepo.webhookSwitchMarker(user, source.id).flatMap {
      case None => Future.successful(Left(Gone))
      case Some(marker) =>
        price(source, user, marker).flatMap {
          case Left(refusal) => Future.successful(Left(refusal))
          case Right(priced) =>
            beforeModeWrite(source.id)
            dataSourceRepo.writeWebhookMode(user, source, rename, marker, priced, now).flatMap {
              case true                          => Future.successful(Right(()))
              case false if tries < MaxAttempts  => attempt(source, rename, user, now, tries + 1)
              case false                         => Future.successful(Left(Moving))
            }
        }
    }

  /** Only a `replace` source with rows and no state needs a price: a state row means every stored delivery was priced when it was stored. */
  private def price(source: WebhookSource, user: AuthenticatedUser, marker: WebhookSwitchMarker)
      : Future[Either[ServiceError, Option[PricedDelivery]]] =
    marker.newestPayload match {
      case Some(payload) if source.config.incremental && !marker.incremental && !marker.hasState =>
        dataSourceRepo.unpricedWebhookDelivery(user, source.id, payload).flatMap {
          // Replaced between the two reads: the write sees another newest delivery and starts again.
          case None => Future.successful(Right(None))
          case Some(stored) =>
            engine.priceStoredDelivery(source.name, stored.rows).map {
              case Left(e) =>
                Left(SourceReadRefusal.fromThrowable(e, e.getMessage).getOrElse(cannotAdd(e.getMessage)))
              case Right(facts) =>
                if (hasUnstorableName(stored.columns, facts.shape)) Left(unstorableName())
                else ColumnMerge.violation(stored.columns, facts.shape) match {
                  case Some(reason) => Left(cannotAdd(reason))
                  case None         => Right(Some(PricedDelivery(stored.payloadId, facts.shape, facts.heapBytes)))
                }
            }
        }
      case _ => Future.successful(Right(None))
    }

  /** The switch writes a shape built from the stored names, so they pass the rule a delivery's names pass ([[StorableJson]]). Only here: a
   *  later delivery's own names are checked at ingest, and what the source already holds is read, not judged again. */
  private def hasUnstorableName(columns: Vector[SchemaField], shape: StoredShape): Boolean = {
    val names = columns.iterator.map(_.name) ++ shape.structPaths.iterator ++ shape.mapPaths.iterator ++ shape.untyped.iterator
    !names.forall(StorableJson.storableText)
  }

  private def unstorableName(): ServiceError = {
    log.info("Switch to incremental refused: a stored field name cannot be stored and read back")
    ServiceError.UnprocessableEntity(UnstorableNameMessage)
  }

  private def cannotAdd(reason: String): ServiceError = {
    log.info("Switch to incremental refused: the stored rows are past a limit")
    ServiceError.UnprocessableEntity(s"The rows this source holds are already past what a source can add to; create a new source. $reason")
  }
}

object WebhookSyncModeSwitch {
  private val MaxAttempts = 3

  private val UnstorableNameMessage: String =
    "A field name in the rows this source holds has U+0000, U+FFFF or an unpaired surrogate, which cannot be stored and read back. " +
      "Switch again after a delivery has replaced these rows, or create a new source."

  private val Gone: ServiceError = ServiceError.NotFound("Data source not found")
  private val Moving: ServiceError =
    ServiceError.ServiceUnavailable("The source kept receiving deliveries while it was being switched; try again shortly",
      SourceReadLimits.BusyRetryAfterSeconds)
}
