package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, DataSourceResponse, PreviewSourceResponse, WebhookCreateSourceRequest, WebhookSourceConfigPayload}
import com.helio.domain.engine.{InProcessPipelineEngine, PipelineRowJson, SourceReadLimitException}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model._
import com.helio.services.auth.AuthRefusal
import com.helio.services.{ServiceError, SourceReadRefusal}
import spray.json.JsObject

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
            dataSourceRepo.insert(source, user).map { inserted =>
              audit(Some(inserted.id.value), user)
              Right(CreateSourceResponse(DataSourceResponse.fromDomain(inserted, Vector.empty), None, None))
            }
        }
    }

  /** Its own engine, only ever handed webhook sources (which touch no file system or connector), so the stored rows are read, claimed and
   *  flattened exactly as a run does it and are never parsed any other way. */
  private lazy val webhookEngine = new InProcessPipelineEngine(fileSystem = null, rowsPoolOverride = webhookRowsPool)

  private[sources] def previewWebhook(source: WebhookSource): Future[Either[ServiceError, PreviewSourceResponse]] =
    webhookEngine
      .loadRowsWithStats(source, dataSourceRepo)
      .map { case (rows, _) =>
        Right(PreviewSourceResponse(rows.take(10).map(r => JsObject(PipelineRowJson.rowToJsMap(r))).toVector, Vector.empty))
          : Either[ServiceError, PreviewSourceResponse]
      }
      .recover { case e: SourceReadLimitException =>
        Left(SourceReadRefusal.fromThrowable(e, e.getMessage).getOrElse(ServiceError.UnprocessableEntity(e.getMessage)))
      }
}

object SourceWebhookOps {
  val NothingToFetch: String = "A webhook source is updated by its next delivery; there is nothing to fetch"
}
