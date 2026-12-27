package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, InferredSchemaResponse, PreviewSourceResponse, SnowflakeCreateSourceRequest, SnowflakeInferRequest, SnowflakeSourceConfigPayload, TestConnectionResponse}
import com.helio.domain.connectors.{SnowflakeConnectorDriver, SnowflakePrivateKey}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.ConnectorCredentialEncryptionFailed
import com.helio.services.auth.AuthRefusal
import com.helio.services.{ServiceError, SourceReadRefusal}

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

/** HEL-542: create, infer, test, refresh and preview of `snowflake` sources, the counterpart of [[SourceS3Ops]]. Same rules:
 *
 *  - the `snowflakeSource` flag is checked FIRST by create, infer and test (a refused call parses and stores nothing, and reads no key);
 *  - every field and the private key are checked BEFORE anything is stored or sent, the key is stored with the source in one transaction and read
 *    back with the owner's id on every read; nothing here returns, logs or echoes it: a refusal is a fixed message;
 *  - a failed read is a curated 4xx (never a 500) with no key or token. */
private[sources] trait SourceSnowflakeOps { self: SourceService =>

  private def unavailable[A]: Future[Either[ServiceError, A]] =
    Future.successful(Left(ServiceError.InternalError("The Snowflake connector is not configured on this server")))

  private def whenOn[A](user: AuthenticatedUser)(body: => Future[Either[ServiceError, A]]): Future[Either[ServiceError, A]] =
    if (snowflake == null) unavailable
    else
      featureGate.require(FeatureFlags.SnowflakeSource, user.id, AuthRefusal.SnowflakeSourceOff).flatMap {
        case Left(refusal) => Future.successful(Left(refusal))
        case Right(())     => body
      }

  /** A read limit keeps its own status (422, or 503 when busy); any other failure is the user's account, key or query, so 422 with the
   *  connector's curated text. */
  private def failure(err: String): ServiceError = SourceReadRefusal.fromConnectorError(err).getOrElse(ServiceError.UnprocessableEntity(err))

  /** The pre-store checks: every field present, the key's shape, then the config (account, names, read-only query). The returned config carries
   *  the key's public fingerprint and no credential link yet. */
  private[services] def validateSnowflakeCreate(payload: SnowflakeSourceConfigPayload): Either[ServiceError, (SnowflakeSourceConfig, String, SnowflakePrivateKey)] =
    (for {
      draft <- SnowflakeSourceConfigPayload.draftConfig(payload)
      pem   <- payload.privateKey.map(_.trim).filter(_.nonEmpty).toRight("privateKey is required")
      _     <- SnowflakeConnectorDriver.validateConfig(draft)
      key   <- SnowflakePrivateKey.parse(pem)
    } yield (draft.copy(keyFingerprint = key.fingerprint), pem, key)).left.map(ServiceError.BadRequest(_))

  def createSnowflake(request: SnowflakeCreateSourceRequest, user: AuthenticatedUser): Future[Either[ServiceError, CreateSourceResponse]] =
    whenOn(user) {
      validateSnowflakeCreate(request.config) match {
        case Left(err) => Future.successful(Left(err))
        case Right((draft, pem, _)) =>
          val now = Instant.now()
          val sid = DataSourceId(UUID.randomUUID().toString)
          dataSourceRepo
            .insertWithCredential(user, snowflake.credentialRepo, pem, sid, DataSourceKind.Snowflake) { credentialId =>
              SnowflakeSource(sid, request.name, user.id, now, now, draft.copy(credentialId = credentialId))
            }
            .flatMap { inserted =>
              cleaningUpOnFailure(inserted, user) {
                CreateSourceEnvelope.build(snowflake, inserted.config, inserted, now, dataSourceRepo, user).map { response =>
                  audit(Some(inserted.id.value), user)
                  Right(response): Either[ServiceError, CreateSourceResponse]
                }
              }
            }
            .recover { case _: ConnectorCredentialEncryptionFailed => Left(ServiceError.InternalError("Secret storage is not configured on this server")) }
      }
    }

  def inferSnowflake(request: SnowflakeInferRequest, user: AuthenticatedUser): Future[Either[ServiceError, InferredSchemaResponse]] =
    whenOn(user) {
      validateSnowflakeCreate(request.config) match {
        case Left(err) => Future.successful(Left(err))
        case Right((config, _, key)) =>
          snowflake.inferSchemaWithKey(config, () => Future.successful(Right(key)), user.id).map {
            case Left(err)     => Left(failure(err))
            case Right(schema) => Right(toInferredSchema(schema))
          }
      }
    }

  def testSnowflake(request: SnowflakeInferRequest, user: AuthenticatedUser): Future[Either[ServiceError, TestConnectionResponse]] =
    whenOn(user) {
      validateSnowflakeCreate(request.config) match {
        case Left(err) => Future.successful(Left(err))
        case Right((config, _, key)) =>
          snowflake.testWithKey(config, () => Future.successful(Right(key)), user.id).map {
            case Right(()) => Right(TestConnectionResponse(ok = true, error = None))
            case Left(err) => Right(TestConnectionResponse(ok = false, error = Some(err)))
          }
      }
    }

  private[sources] def refreshSnowflake(source: SnowflakeSource, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    if (snowflake == null) unavailable
    else
      snowflake.inferSchemaFor(source.config, source.ownerId).flatMap {
        case Left(err) => Future.successful(Left(failure(err)))
        case Right(schema) =>
          dataSourceRepo.upsertInferredSchema(source.id, SchemaInferenceFacade.toSchemaFields(schema), Instant.now(), user).map {
            case Some(ds) => Right(ds)
            case None     => Left(ServiceError.NotFound("Data source not found"))
          }
      }

  private[sources] def previewSnowflake(source: SnowflakeSource): Future[Either[ServiceError, PreviewSourceResponse]] =
    if (snowflake == null) unavailable
    else
      snowflake.preview(source.config, source.ownerId).map {
        case Left(err) =>
          Left(SourceReadRefusal.fromConnectorError(err).fold[ServiceError](ServiceError.UnprocessableEntity(err))(_ =>
            SourceReadRefusal.namedConnectorFailure(err, source.name)))
        case Right(outcome) => Right(PreviewSourceResponse(outcome.rows, Vector.empty))
      }
}
