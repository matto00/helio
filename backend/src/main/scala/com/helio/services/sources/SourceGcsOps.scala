package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, GcsCreateSourceRequest, GcsInferRequest, GcsSourceConfigPayload, InferredSchemaResponse, PreviewSourceResponse, TestConnectionResponse}
import com.helio.domain.connectors.{GcsConnectorDriver, ServiceAccountKey}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.ConnectorCredentialEncryptionFailed
import com.helio.services.auth.AuthRefusal
import com.helio.services.{ServiceError, SourceReadRefusal}

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

/** HEL-564: create, infer, test, refresh and preview of `gcs` sources, the counterpart of [[SourceBigQueryOps]]. Same rules, plus the flag:
 *
 *  - the `gcsSource` flag is checked FIRST by create, infer and test (a refused call parses and stores nothing, and reads no key);
 *  - the key is validated BEFORE anything is stored (`ServiceAccountKey.parse`), stored with the source in one transaction, and read back with the
 *    owner's id on every read; nothing here returns, logs or echoes it: a refusal is a fixed message;
 *  - a failed read of the object is a curated 4xx (never a 500) with no key, token or upstream body. */
private[sources] trait SourceGcsOps { self: SourceService =>

  private def unavailable[A]: Future[Either[ServiceError, A]] =
    Future.successful(Left(ServiceError.InternalError("The Google Cloud Storage connector is not configured on this server")))

  private def whenOn[A](user: AuthenticatedUser)(body: => Future[Either[ServiceError, A]]): Future[Either[ServiceError, A]] =
    if (gcs == null) unavailable
    else
      featureGate.require(FeatureFlags.GcsSource, user.id, AuthRefusal.GcsSourceOff).flatMap {
        case Left(refusal) => Future.successful(Left(refusal))
        case Right(())     => body
      }

  /** The curated 4xx of a failed `gcs` read: a read limit keeps its own status (422, or 503 when busy); any other failure is the user's bucket,
   *  object or key, so 422 with the connector's fixed text. */
  private def failure(err: String): ServiceError = SourceReadRefusal.fromConnectorError(err).getOrElse(ServiceError.UnprocessableEntity(err))

  /** The pre-store checks: the config shape (bucket, object path, format, row cap) then the key. */
  private[services] def validateGcsCreate(payload: GcsSourceConfigPayload): Either[ServiceError, (GcsSourceConfig, ServiceAccountKey, String)] =
    (for {
      draft <- GcsSourceConfigPayload.draftConfig(payload)
      _     <- GcsConnectorDriver.validateConfig(draft)
      raw   <- payload.serviceAccountKey.filter(_.trim.nonEmpty).toRight("serviceAccountKey is required")
      key   <- ServiceAccountKey.parse(raw)
    } yield (draft.copy(clientEmail = key.clientEmail), key, raw)).left.map(ServiceError.BadRequest(_))

  def createGcs(request: GcsCreateSourceRequest, user: AuthenticatedUser): Future[Either[ServiceError, CreateSourceResponse]] =
    whenOn(user) {
      validateGcsCreate(request.config) match {
        case Left(err) => Future.successful(Left(err))
        case Right((draft, key, raw)) =>
          val now = Instant.now()
          val sid = DataSourceId(UUID.randomUUID().toString)
          dataSourceRepo
            .insertWithCredential(user, gcs.credentialRepo, raw, sid, DataSourceKind.Gcs) { credentialId =>
              GcsSource(sid, request.name, user.id, now, now, draft.copy(credentialId = credentialId, clientEmail = key.clientEmail))
            }
            .flatMap { inserted =>
              cleaningUpOnFailure(inserted, user) {
                CreateSourceEnvelope.build(gcs, inserted.config, inserted, now, dataSourceRepo, user).map { response =>
                  audit(Some(inserted.id.value), user)
                  Right(response): Either[ServiceError, CreateSourceResponse]
                }
              }
            }
            .recover { case _: ConnectorCredentialEncryptionFailed => Left(ServiceError.InternalError("Secret storage is not configured on this server")) }
      }
    }

  def inferGcs(request: GcsInferRequest, user: AuthenticatedUser): Future[Either[ServiceError, InferredSchemaResponse]] =
    whenOn(user) {
      validateGcsCreate(request.config) match {
        case Left(err) => Future.successful(Left(err))
        case Right((config, key, _)) =>
          gcs.inferSchemaWithKey(config, () => Future.successful(Right(key)), user.id).map {
            case Left(err)     => Left(failure(err))
            case Right(schema) => Right(toInferredSchema(schema))
          }
      }
    }

  def testGcs(request: GcsInferRequest, user: AuthenticatedUser): Future[Either[ServiceError, TestConnectionResponse]] =
    whenOn(user) {
      validateGcsCreate(request.config) match {
        case Left(err) => Future.successful(Left(err))
        case Right((config, key, _)) =>
          gcs.testWithKey(config, () => Future.successful(Right(key)), user.id).map {
            case Right(())  => Right(TestConnectionResponse(ok = true, error = None))
            case Left(err)  => Right(TestConnectionResponse(ok = false, error = Some(err)))
          }
      }
    }

  private[sources] def refreshGcs(source: GcsSource, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    if (gcs == null) unavailable
    else
      gcs.inferSchemaFor(source.config, source.ownerId).flatMap {
        case Left(err) => Future.successful(Left(failure(err)))
        case Right(schema) =>
          dataSourceRepo.upsertInferredSchema(source.id, SchemaInferenceFacade.toSchemaFields(schema), Instant.now(), user).map {
            case Some(ds) => Right(ds)
            case None     => Left(ServiceError.NotFound("Data source not found"))
          }
      }

  private[sources] def previewGcs(source: GcsSource): Future[Either[ServiceError, PreviewSourceResponse]] =
    if (gcs == null) unavailable
    else
      gcs.fetchInUnit(source.config, 10, source.ownerId, null).map {
        case Left(err) =>
          Left(SourceReadRefusal.fromConnectorError(err).fold[ServiceError](ServiceError.UnprocessableEntity(err))(_ =>
            SourceReadRefusal.namedConnectorFailure(err, source.name)))
        case Right(outcome) => Right(PreviewSourceResponse(outcome.rows, Vector.empty))
      }
}
