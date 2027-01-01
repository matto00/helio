package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, DataSourceResponse, PreviewSourceResponse, WebhookCreateSourceRequest, WebhookSourceConfigPayload}
import com.helio.domain.connectors.ObjectPreviewRows
import com.helio.domain.engine.{InProcessPipelineEngine, PipelineRowJson, PreRead, SourceReadLimitException, SourceReadStats}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.SchemaScope
import com.helio.services.auth.AuthRefusal
import com.helio.services.{ServiceError, SourceReadRefusal}
import spray.json.{JsObject, JsValue}

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

/** HEL-604: create and preview of `webhook` sources. A push source has nothing to fetch, so infer, test, refresh and a config edit refuse
 *  with [[SourceWebhookOps.NothingToFetch]] wherever they are asked. */
private[sources] trait SourceWebhookOps { self: SourceService =>

  def createWebhook(request: WebhookCreateSourceRequest, user: AuthenticatedUser): Future[Either[ServiceError, CreateSourceResponse]] =
    featureGate.require(FeatureFlags.WebhookSource, user.id, AuthRefusal.WebhookSourceOff).flatMap {
      case Left(refusal) => Future.successful(Left(refusal))
      case Right(()) =>
        WebhookSourceConfigPayload.toDomain(request.config) match {
          case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
          case Right(config) =>
            val now    = Instant.now()
            val source = WebhookSource(DataSourceId(UUID.randomUUID().toString), request.name, user.id, now, now, config)
            val saved =
              if (config.incremental) dataSourceRepo.insertIncrementalWebhook(source, user) else dataSourceRepo.insert(source, user)
            saved.map { inserted =>
              audit(Some(inserted.id.value), user)
              Right(CreateSourceResponse(DataSourceResponse.fromDomain(inserted, Vector.empty), None, None))
            }
        }
    }

  /** Its own engine, only ever handed webhook sources (which touch no file system or connector), so the stored rows are read, claimed and
   *  flattened exactly as a run does it and are never parsed any other way. */
  private lazy val webhookEngine = new InProcessPipelineEngine(fileSystem = null, rowsPoolOverride = webhookRowsPool)

  private[sources] lazy val storedLists = new StoredSchemaLists(dataSourceRepo)

  /** `replace` shows the first rows. HEL-606 D10: `incremental` reads only the newest deliveries that hold that many and shows the newest rows,
   *  in arrival order, so a sender's test event is in sight. HEL-2285: the columns are the stored schema's in both modes, since the rows in hand
   *  need not hold them all: a column can be in older deliveries only, or stay listed after its rows were dropped. */
  private[sources] def previewWebhook(source: WebhookSource, user: AuthenticatedUser): Future[Either[ServiceError, PreviewSourceResponse]] = {
    val newest = source.config.incremental
    if (newest) dataSourceRepo.readStoredWebhookRows(source.id, Some(PreviewRows)).flatMap(previewStored(source, _, user))
    else previewOf(source.id, webhookEngine.loadRowsWithStats(source, dataSourceRepo), newest = false, user)
  }

  /** The newest stored rows of a source that keeps its rows (HEL-2279: a synced incremental SQL source too). */
  private[sources] def previewStored(source: DataSource, stored: StoredWebhookRows, user: AuthenticatedUser)
      : Future[Either[ServiceError, PreviewSourceResponse]] =
    previewOf(source.id, webhookEngine.loadRowsWithStats(source, dataSourceRepo, pre = Some(PreRead.WebhookRows(stored))), newest = true, user)

  private def previewOf(id: DataSourceId, read: Future[(Seq[PipelineRowJson.Row], SourceReadStats)], newest: Boolean, user: AuthenticatedUser)
      : Future[Either[ServiceError, PreviewSourceResponse]] =
    read
      .flatMap { case (rows, _) =>
        val shown = if (newest) rows.takeRight(PreviewRows) else rows.take(PreviewRows)
        withStoredColumns(id, user, shown.map(r => JsObject(PipelineRowJson.rowToJsMap(r))).toVector)
      }
      .recover { case e: SourceReadLimitException =>
        Left(SourceReadRefusal.fromThrowable(e, e.getMessage).getOrElse(ServiceError.UnprocessableEntity(e.getMessage)))
      }

  /** Read after the rows. A source deleted between the two reads adds no name. */
  private def withStoredColumns(id: DataSourceId, user: AuthenticatedUser, rows: Vector[JsValue]): Future[Either[ServiceError, PreviewSourceResponse]] = {
    val scope = SchemaScope.Owned(user)
    storedLists.withLists(Vector(StoredSchemaRef(id, scope))) { lookup =>
      val names = lookup.get(id, scope).fold(Vector.empty[String])(_.map(_.name))
      Future.successful(Right(PreviewSourceResponse(ObjectPreviewRows.withColumns(rows, names), Vector.empty)))
    }
  }

  private[sources] final val PreviewRows = 10
}

object SourceWebhookOps {
  val NothingToFetch: String = "A webhook source is updated by its next delivery; there is nothing to fetch"
}
