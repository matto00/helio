package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, PreviewSourceResponse, TwitchCreateSourceRequest}
import com.helio.domain.connectors.TwitchMessages
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model._
import com.helio.services.auth.AuthRefusal
import com.helio.services.{ServiceError, SourceReadRefusal}

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

/** HEL-2257: create, refresh and preview of `twitch` sources, and the refusal of infer and test (the columns are fixed per dataset). The
 *  `twitchSource` flag is checked FIRST; the channel comes from the caller's own grant, never from the request. */
private[sources] trait SourceTwitchOps { self: SourceService =>

  private def twitchUnavailable[A]: Future[Either[ServiceError, A]] =
    Future.successful(Left(ServiceError.InternalError("The Twitch connector is not configured on this server")))

  private def whenTwitchOn[A](user: AuthenticatedUser)(body: => Future[Either[ServiceError, A]]): Future[Either[ServiceError, A]] =
    if (twitch == null || twitchGrants == null) twitchUnavailable
    else
      featureGate.require(FeatureFlags.TwitchSource, user.id, AuthRefusal.TwitchSourceOff).flatMap {
        case Left(refusal) => Future.successful(Left(refusal))
        case Right(())     => body
      }

  def createTwitch(request: TwitchCreateSourceRequest, user: AuthenticatedUser): Future[Either[ServiceError, CreateSourceResponse]] =
    whenTwitchOn(user) {
      request.config.dataset.flatMap(TwitchDataset.parse) match {
        case None =>
          Future.successful(Left(ServiceError.BadRequest(s"dataset must be one of ${TwitchDataset.all.map(_.id).mkString(", ")}")))
        case Some(dataset) =>
          twitchGrants.find(user.id).flatMap {
            case None => Future.successful(Left(ServiceError.BadRequest(TwitchMessages.ConnectToCreate)))
            case Some(grant) if grant.refreshCredentialId.isEmpty =>
              Future.successful(Left(ServiceError.BadRequest(TwitchMessages.ReconnectToCreate)))
            case Some(grant) =>
              val now = Instant.now()
              val source = TwitchSource(
                DataSourceId(UUID.randomUUID().toString), request.name, user.id, now, now,
                TwitchSourceConfig(dataset.id, grant.twitchUserId, grant.login)
              )
              dataSourceRepo.insert(source, user).flatMap { inserted =>
                cleaningUpOnFailure(inserted, user) {
                  CreateSourceEnvelope.build(twitch, source.config, inserted, now, dataSourceRepo, user).map { response =>
                    audit(Some(inserted.id.value), user)
                    Right(response): Either[ServiceError, CreateSourceResponse]
                  }
                }
              }
          }
      }
    }

  /** `infer` and `test` of a source that does not exist yet: there is nothing to infer or test. */
  def refuseTwitchProbe[A](user: AuthenticatedUser): Future[Either[ServiceError, A]] =
    whenTwitchOn(user)(
      Future.successful(Left(ServiceError.BadRequest("A Twitch source has fixed columns: there is nothing to infer or test; create the source")))
    )

  private[sources] def refreshTwitch(source: TwitchSource, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    if (twitch == null) twitchUnavailable
    else
      twitch.schemaFor(source.config, source.ownerId).flatMap {
        case Left(err) => Future.successful(Left(SourceReadRefusal.fromConnectorError(err).getOrElse(ServiceError.UnprocessableEntity(err))))
        case Right(schema) =>
          dataSourceRepo.upsertInferredSchema(source.id, SchemaInferenceFacade.toSchemaFields(schema), Instant.now(), user).map {
            case Some(ds) => Right(ds)
            case None     => Left(ServiceError.NotFound("Data source not found"))
          }
      }

  private[sources] def previewTwitch(source: TwitchSource): Future[Either[ServiceError, PreviewSourceResponse]] =
    if (twitch == null) twitchUnavailable
    else
      twitch.read(source.config, source.ownerId).map {
        case Left(err) =>
          Left(SourceReadRefusal.fromConnectorError(err).fold[ServiceError](ServiceError.UnprocessableEntity(err))(_ =>
            SourceReadRefusal.namedConnectorFailure(err, source.name)))
        case Right(rows) => Right(PreviewSourceResponse(rows, Vector.empty))
      }
}
