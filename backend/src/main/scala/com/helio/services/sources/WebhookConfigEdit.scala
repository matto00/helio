package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, DataSourceResponse}
import com.helio.domain.connectors.{SchemaUnit, WeightedReadPool}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{AuthenticatedUser, DataSourceColumns, DataSourceId, WebhookSource, WebhookSourceConfig}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import com.helio.services.ServiceError
import com.helio.services.auth.AuthRefusal
import com.helio.services.features.FeatureGate
import spray.json._

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}

/** HEL-606 D11, HEL-609 D7: a webhook source's config edit. Its editable keys are `syncMode`, `rowKey` and `skipRepeatedDeliveries`, behind
 *  the `webhookSource` flag; a name sent with them is written in the same transaction. Any other config is refused: there is nothing to
 *  fetch. `audit` takes the saved source and the names of the changed keys, never values. */
private[sources] final class WebhookConfigEdit(
    dataSourceRepo: DataSourceRepository,
    featureGate: FeatureGate,
    rowsPool: WeightedReadPool,
    beforeModeWrite: DataSourceId => Unit,
    audit: (WebhookSource, Vector[String], AuthenticatedUser) => Unit
)(implicit ec: ExecutionContext) {

  private val storedLists = new StoredSchemaLists(dataSourceRepo)
  private val settings    = new WebhookSettingsWrite(dataSourceRepo, rowsPool, beforeModeWrite)

  def patch(source: WebhookSource, rename: Option[String], patch: JsObject, user: AuthenticatedUser, unit: SchemaUnit)
      : Future[Either[ServiceError, CreateSourceResponse]] = {
    val nothingToFetch = Future.successful(Left(ServiceError.BadRequest(SourceWebhookOps.NothingToFetch)))
    if (!patch.fields.keys.exists(WebhookSettingsPatch.Keys)) nothingToFetch
    else
      featureGate.require(FeatureFlags.WebhookSource, user.id, AuthRefusal.WebhookSourceOff).flatMap {
        case Left(refusal)                                                        => Future.successful(Left(refusal))
        case Right(()) if !patch.fields.keySet.subsetOf(WebhookSettingsPatch.Keys) => nothingToFetch
        case Right(()) =>
          WebhookSettingsPatch.parse(patch) match {
            case Left(err)     => Future.successful(Left(ServiceError.BadRequest(err)))
            case Right(parsed) => write(source, parsed, rename, user, unit)
          }
      }
  }

  private def write(source: WebhookSource, patch: WebhookSettingsPatch, rename: Option[String], user: AuthenticatedUser, unit: SchemaUnit)
      : Future[Either[ServiceError, CreateSourceResponse]] =
    // HEL-2239 D6: the answer's column list is claimed before anything is saved.
    storedLists.held(source, SchemaScope.Owned(user), unit).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(held) =>
        settings.write(source, patch, rename, user, Instant.now()).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right((before, after)) =>
            // Read back: the name may have been changed by someone else since this request first read it.
            dataSourceRepo.findByIdOwned(source.id, user).map {
              case Some(saved: WebhookSource) =>
                audit(saved, changed(before, after), user)
                val answered = DataSourceColumns.attach(saved, held.inferredSchema)
                Right(CreateSourceResponse(DataSourceResponse.fromDomain(answered, answered.inferredSchema), None, None))
              case _ => Left(ServiceError.NotFound("Data source not found"))
            }
        }
    }

  private def changed(before: WebhookSourceConfig, after: WebhookSourceConfig): Vector[String] =
    Vector("syncMode" -> (before.syncMode != after.syncMode), "rowKey" -> (before.rowKey != after.rowKey),
      "skipRepeatedDeliveries" -> (before.skipRepeatedDeliveries != after.skipRepeatedDeliveries)).collect { case (name, true) => name }
}
