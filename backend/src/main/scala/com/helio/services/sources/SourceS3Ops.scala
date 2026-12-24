package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, InferredSchemaResponse, PreviewSourceResponse, S3CreateSourceRequest, S3InferRequest, S3SourceConfigPayload, TestConnectionResponse}
import com.helio.domain.connectors.{S3AccessKey, S3ConnectorDriver}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.ConnectorCredentialEncryptionFailed
import com.helio.services.auth.AuthRefusal
import com.helio.services.{ServiceError, SourceReadRefusal}

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

/** HEL-568: create, infer, test, refresh and preview of `s3` sources, the counterpart of [[SourceGcsOps]]. Same rules:
 *
 *  - the `s3Source` flag is checked FIRST by create, infer and test (a refused call parses and stores nothing, and reads no key);
 *  - the access key is validated BEFORE anything is stored (`S3AccessKey.validated`), stored with the source in one transaction, and read back with the
 *    owner's id on every read; nothing here returns, logs or echoes it: a refusal is a fixed message;
 *  - a missing or blank key id or secret is a `400` and nothing is read: there is no other credential to fall back to;
 *  - a failed read of the object is a curated 4xx (never a 500) with no key, signature or upstream body. */
private[sources] trait SourceS3Ops { self: SourceService =>

  private def unavailable[A]: Future[Either[ServiceError, A]] =
    Future.successful(Left(ServiceError.InternalError("The Amazon S3 connector is not configured on this server")))

  private def whenOn[A](user: AuthenticatedUser)(body: => Future[Either[ServiceError, A]]): Future[Either[ServiceError, A]] =
    if (s3 == null) unavailable
    else
      featureGate.require(FeatureFlags.S3Source, user.id, AuthRefusal.S3SourceOff).flatMap {
        case Left(refusal) => Future.successful(Left(refusal))
        case Right(())     => body
      }

  /** The curated 4xx of a failed `s3` read: a read limit keeps its own status (422, or 503 when busy); any other failure is the user's bucket,
   *  object or keys, so 422 with the connector's fixed text. */
  private def failure(err: String): ServiceError = SourceReadRefusal.fromConnectorError(err).getOrElse(ServiceError.UnprocessableEntity(err))

  /** The pre-store checks: the keys are present, then the config shape (bucket, object path, region, endpoint, format, row cap), then the key shape.
   *  The returned config has the endpoint in its stored, canonical form. */
  private[services] def validateS3Create(payload: S3SourceConfigPayload): Either[ServiceError, (S3SourceConfig, S3AccessKey)] =
    (for {
      keyId  <- payload.accessKeyId.map(_.trim).filter(_.nonEmpty).toRight("accessKeyId is required")
      secret <- payload.secretAccessKey.map(_.trim).filter(_.nonEmpty).toRight("secretAccessKey is required")
      draft  <- S3SourceConfigPayload.draftConfig(payload)
      canon  <- draft.endpoint.fold[Either[String, Option[String]]](Right(None))(e => S3ConnectorDriver.validateEndpoint(e).map(Some(_)))
      config  = draft.copy(endpoint = canon)
      _      <- S3ConnectorDriver.validateConfig(config)
      key    <- S3AccessKey.validated(keyId, secret)
    } yield (config, key)).left.map(ServiceError.BadRequest(_))

  def createS3(request: S3CreateSourceRequest, user: AuthenticatedUser): Future[Either[ServiceError, CreateSourceResponse]] =
    whenOn(user) {
      validateS3Create(request.config) match {
        case Left(err) => Future.successful(Left(err))
        case Right((draft, key)) =>
          val now = Instant.now()
          val sid = DataSourceId(UUID.randomUUID().toString)
          dataSourceRepo
            .insertWithCredential(user, s3.credentialRepo, key.toJson, sid, DataSourceKind.S3) { credentialId =>
              S3Source(sid, request.name, user.id, now, now, draft.copy(credentialId = credentialId))
            }
            .flatMap { inserted =>
              cleaningUpOnFailure(inserted, user) {
                CreateSourceEnvelope.build(s3, inserted.config, inserted, now, dataSourceRepo, user).map { response =>
                  audit(Some(inserted.id.value), user)
                  Right(response): Either[ServiceError, CreateSourceResponse]
                }
              }
            }
            .recover { case _: ConnectorCredentialEncryptionFailed => Left(ServiceError.InternalError("Secret storage is not configured on this server")) }
      }
    }

  def inferS3(request: S3InferRequest, user: AuthenticatedUser): Future[Either[ServiceError, InferredSchemaResponse]] =
    whenOn(user) {
      validateS3Create(request.config) match {
        case Left(err) => Future.successful(Left(err))
        case Right((config, key)) =>
          s3.inferSchemaWithKey(config, () => Future.successful(Right(key)), user.id).map {
            case Left(err)     => Left(failure(err))
            case Right(schema) => Right(toInferredSchema(schema))
          }
      }
    }

  def testS3(request: S3InferRequest, user: AuthenticatedUser): Future[Either[ServiceError, TestConnectionResponse]] =
    whenOn(user) {
      validateS3Create(request.config) match {
        case Left(err) => Future.successful(Left(err))
        case Right((config, key)) =>
          s3.testWithKey(config, () => Future.successful(Right(key)), user.id).map {
            case Right(()) => Right(TestConnectionResponse(ok = true, error = None))
            case Left(err) => Right(TestConnectionResponse(ok = false, error = Some(err)))
          }
      }
    }

  private[sources] def refreshS3(source: S3Source, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    if (s3 == null) unavailable
    else
      s3.inferSchemaFor(source.config, source.ownerId).flatMap {
        case Left(err) => Future.successful(Left(failure(err)))
        case Right(schema) =>
          dataSourceRepo.upsertInferredSchema(source.id, SchemaInferenceFacade.toSchemaFields(schema), Instant.now(), user).map {
            case Some(ds) => Right(ds)
            case None     => Left(ServiceError.NotFound("Data source not found"))
          }
      }

  private[sources] def previewS3(source: S3Source): Future[Either[ServiceError, PreviewSourceResponse]] =
    if (s3 == null) unavailable
    else
      s3.fetchInUnit(source.config, 10, source.ownerId, null).map {
        case Left(err) =>
          Left(SourceReadRefusal.fromConnectorError(err).fold[ServiceError](ServiceError.UnprocessableEntity(err))(_ =>
            SourceReadRefusal.namedConnectorFailure(err, source.name)))
        case Right(outcome) => Right(PreviewSourceResponse(outcome.rows, Vector.empty))
      }
}
