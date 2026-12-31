package com.helio.services.sources

import com.helio.api.protocols.sources.WebhookConfigCodec
import com.helio.domain.connectors.{RowsUnit, SourceRowsPool, WeightedReadPool}
import com.helio.domain.engine.{ColumnMerge, InProcessPipelineEngine, RowKeyHash, SchemaField, SourceReadLimits, StoredRowsPrice}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, RowKey, StorableJson, StoredShape, WebhookSource, WebhookSourceConfig}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, DeliveryIdWrite, HashablePayload, KeyHashWrite, PricedDelivery, WebhookSettingsChange, WebhookSettingsMarker}
import com.helio.services.{ServiceError, SourceReadRefusal}
import org.slf4j.LoggerFactory
import spray.json.JsArray

import java.time.Instant
import scala.collection.immutable.TreeSet
import scala.concurrent.{ExecutionContext, Future}

/** HEL-606 design D7, D11, HEL-609 D7: writes a change of a webhook source's mode and settings. It changes, removes and reorders no stored
 *  row. On the way to `incremental`, a delivery stored without a price is priced first; a new row key is hashed over the stored rows first.
 *  Both happen outside the source lock, under the claim a read takes, and the write is refused if the source moved in the meantime: then it
 *  starts again, from the config read in the same try, so two edits at once cannot undo each other. */
final class WebhookSettingsWrite(
    dataSourceRepo: DataSourceRepository,
    rowsPool: WeightedReadPool,
    // Between the pricing or hashing and the write; only a spec of a change in between injects one.
    beforeModeWrite: DataSourceId => Unit = _ => ()
)(implicit ec: ExecutionContext) {

  import WebhookSettingsWrite._

  private val log  = LoggerFactory.getLogger(classOf[WebhookSettingsWrite])
  private def pool = if (rowsPool != null) rowsPool else SourceRowsPool.shared
  // Only prices stored text, which touches no file system or connector.
  private val engine = new InProcessPipelineEngine(fileSystem = null, rowsPoolOverride = rowsPool)

  /** `rename` is the name the request holds, if it holds one. Answers the config before and after. */
  private[sources] def write(source: WebhookSource, patch: WebhookSettingsPatch, rename: Option[String], user: AuthenticatedUser, now: Instant)
      : Future[Either[ServiceError, (WebhookSourceConfig, WebhookSourceConfig)]] =
    attempt(source, patch, rename, user, now, 1)

  private def attempt(source: WebhookSource, patch: WebhookSettingsPatch, rename: Option[String], user: AuthenticatedUser, now: Instant,
                      tries: Int): Future[Either[ServiceError, (WebhookSourceConfig, WebhookSourceConfig)]] =
    dataSourceRepo.webhookSettingsMarker(user, source.id).flatMap {
      case None => Future.successful(Left(Gone))
      case Some(marker) =>
        val current = WebhookConfigCodec.decode(marker.config)
        patch.applyTo(current) match {
          case Left(message) => Future.successful(Left(ServiceError.BadRequest(message)))
          case Right(target) =>
            price(source, target, current, user, marker).flatMap {
              case Left(refusal) => Future.successful(Left(refusal))
              case Right(priced) =>
                hashes(source.id, current, target, priced, user).flatMap {
                  case Left(refusal) => Future.successful(Left(refusal))
                  case Right(keys) =>
                    beforeModeWrite(source.id)
                    val change = WebhookSettingsChange(target, rename, priced, keys, idsOf(current, target, now), now)
                    dataSourceRepo.writeWebhookSettings(user, source.id, marker, change).flatMap {
                      case true                         => Future.successful(Right(current -> target))
                      case false if tries < MaxAttempts => attempt(source, patch, rename, user, now, tries + 1)
                      case false                        => Future.successful(Left(Moving))
                    }
                }
            }
        }
    }

  private def idsOf(current: WebhookSourceConfig, target: WebhookSourceConfig, now: Instant): DeliveryIdWrite =
    if (target.skipRepeatedDeliveries == current.skipRepeatedDeliveries) DeliveryIdWrite.Keep
    else if (target.skipRepeatedDeliveries) DeliveryIdWrite.Restart(now)
    else DeliveryIdWrite.Forget

  /** New columns are hashed over every stored row; a removed key removes the hashes; otherwise they stand. */
  private def hashes(id: DataSourceId, current: WebhookSourceConfig, target: WebhookSourceConfig, priced: Option[PricedDelivery],
                     user: AuthenticatedUser): Future[Either[ServiceError, KeyHashWrite]] =
    target.rowKey match {
      case Some(key) if !current.rowKey.exists(_.columns == key.columns) =>
        val shape = priced.fold(dataSourceRepo.webhookStoredShape(user, id))(p => Future.successful(p.shape))
        shape.zip(dataSourceRepo.webhookHashablePayloads(user, id)).flatMap { case (decided, payloads) =>
          hashStored(id, key, decided, priced, batchesOf(payloads), user, KeyHashWrite.Replace(Vector.empty, 0L, TreeSet.empty[String]))
        }
      case Some(_) => Future.successful(Right(KeyHashWrite.Keep))
      case None    => Future.successful(Right(if (current.rowKey.isDefined) KeyHashWrite.Clear else KeyHashWrite.Keep))
    }

  /** One batch of texts at a time under its claim, one delivery parsed at a time. */
  private def hashStored(id: DataSourceId, key: RowKey, shape: StoredShape, priced: Option[PricedDelivery],
                         batches: Vector[Vector[HashablePayload]], user: AuthenticatedUser, done: KeyHashWrite.Replace)
      : Future[Either[ServiceError, KeyHashWrite]] =
    batches.headOption match {
      case None => Future.successful(Right(done))
      case Some(batch) =>
        // A delivery priced just now has no price in the store yet.
        val claim = math.min(pool.capacity, batch.map { p =>
          p.heapBytes.orElse(priced.map(_.heapBytes)).getOrElse(p.byteCount * StoredRowsPrice.UnpricedBytesPerByte)
        }.sum)
        RowsUnit.run(null, claim, pool) { account =>
          if (!account.charge(claim)) Future.successful(Left(SourceReadLimits.SourceRowsBusyMessage))
          else
            dataSourceRepo.webhookPayloadTexts(user, id, batch.map(_.seq)).map { texts =>
              val skipped = batch.iterator.map(p => p.seq -> p.skippedRows).toMap
              Right(texts.map { case (seq, text) =>
                val rows = WebhookPayloadReader.parseStored(text) match {
                  case JsArray(es) => es
                  case _           => Vector.empty
                }
                // Rows the cap has skipped are no longer stored: neither their keys nor their values count.
                val hashed = RowKeyHash.ofRows(id.value, key.columns, rows, shape.mapPaths, skipped(seq))
                (seq, hashed, (skipped(seq) until rows.size).count(isKeyless(hashed.keys, _)).toLong)
              })
            }
        }.flatMap {
          case Left(_) => Future.successful(Left(Busy))
          case Right(batchHashed) =>
            val next = batchHashed.foldLeft(done) { case (acc, (seq, hashed, withoutKey)) =>
              KeyHashWrite.Replace(acc.bySeq :+ (seq -> hashed.keys), acc.rowsWithoutKey + withoutKey, acc.columnsWithValue ++ hashed.columnsWithValue)
            }
            hashStored(id, key, shape, priced, batches.tail, user, next)
        }
    }

  private def isKeyless(keys: Array[Byte], row: Int): Boolean =
    (row * RowKeyHash.Bytes until (row + 1) * RowKeyHash.Bytes).forall(keys(_) == 0)

  private def batchesOf(payloads: Vector[HashablePayload]): Vector[Vector[HashablePayload]] = {
    val (done, open, _) = payloads.foldLeft((Vector.empty[Vector[HashablePayload]], Vector.empty[HashablePayload], 0L)) {
      case ((done, open, bytes), p) =>
        if (open.nonEmpty && bytes + p.byteCount > HashBatchBytes) (done :+ open, Vector(p), p.byteCount.toLong)
        else (done, open :+ p, bytes + p.byteCount)
    }
    if (open.isEmpty) done else done :+ open
  }

  /** Only a `replace` source with rows and no state needs a price: a state row means every stored delivery was priced when it was stored. */
  private def price(source: WebhookSource, target: WebhookSourceConfig, current: WebhookSourceConfig, user: AuthenticatedUser,
                    marker: WebhookSettingsMarker): Future[Either[ServiceError, Option[PricedDelivery]]] =
    marker.newestPayload match {
      case Some(payload) if target.incremental && !current.incremental && !marker.hasState =>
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

object WebhookSettingsWrite {
  private val MaxAttempts    = 3
  private val HashBatchBytes = 2L * 1024 * 1024

  private val UnstorableNameMessage: String =
    "A field name in the rows this source holds has U+0000, U+FFFF or an unpaired surrogate, which cannot be stored and read back. " +
      "Switch again after a delivery has replaced these rows, or create a new source."

  private val Gone: ServiceError = ServiceError.NotFound("Data source not found")
  private val Moving: ServiceError =
    ServiceError.ServiceUnavailable("The source kept receiving deliveries while it was being changed; try again shortly",
      SourceReadLimits.BusyRetryAfterSeconds)
  private val Busy: ServiceError =
    ServiceError.ServiceUnavailable("The server is busy; try again shortly", SourceReadLimits.BusyRetryAfterSeconds)
}
