package com.helio.services.sources

import com.helio.api.protocols.sources.{BigQueryCreateSourceRequest, BigQueryInferRequest, BigQuerySourceConfigPayload, CreateSourceResponse, InferredSchemaResponse, PreviewSourceResponse, TestConnectionResponse}
import com.helio.domain.connectors.{BigQueryConnectorDriver, ConnectorResolveContext, ServiceAccountKey}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.ConnectorCredentialEncryptionFailed
import com.helio.domain.features.FeatureFlags
import com.helio.services.auth.AuthRefusal
import com.helio.services.{ServiceError, SourceReadRefusal}

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

/** HEL-527: create, infer, test, refresh and preview of BigQuery sources, the counterpart of the SQL and REST methods on [[SourceService]].
 *
 *  The service-account key is checked BEFORE anything is stored (`ServiceAccountKey.parse`: shape, PKCS#8, Google's token endpoint only), stored
 *  with the source in one transaction (`DataSourceRepository.insertWithCredential`), and read back with the owner's id on every read. Nothing here
 *  returns, logs or echoes it: a refusal is a fixed message. */
private[sources] trait SourceBigQueryOps { self: SourceService =>

  private def unavailable[A]: Future[Either[ServiceError, A]] =
    Future.successful(Left(ServiceError.InternalError("The BigQuery connector is not configured on this server")))

  /** HEL-2252: the caller's `bigquerySource` flag, before anything is parsed or stored. */
  private def whenOn[A](user: AuthenticatedUser)(body: => Future[Either[ServiceError, A]]): Future[Either[ServiceError, A]] =
    if (bigQuery == null) unavailable
    else
      featureGate.require(FeatureFlags.BigQuerySource, user.id, AuthRefusal.BigQuerySourceOff).flatMap {
        case Left(refusal) => Future.successful(Left(refusal))
        case Right(())     => body
      }

  /** The pre-store checks: the config shape (read mode, identifiers, the read-only guard) then the key. */
  private[services] def validateBigQueryCreate(payload: BigQuerySourceConfigPayload): Either[ServiceError, (BigQuerySourceConfig, ServiceAccountKey, String)] =
    (for {
      draft <- BigQuerySourceConfigPayload.draftConfig(payload)
      _     <- BigQueryConnectorDriver.validateConfig(draft)
      raw   <- payload.serviceAccountKey.filter(_.trim.nonEmpty).toRight("serviceAccountKey is required")
      key   <- ServiceAccountKey.parse(raw)
    } yield (draft, key, raw)).left.map(ServiceError.BadRequest(_))

  def createBigQuery(request: BigQueryCreateSourceRequest, user: AuthenticatedUser): Future[Either[ServiceError, CreateSourceResponse]] =
    whenOn(user) {
      validateBigQueryCreate(request.config) match {
        case Left(err) => Future.successful(Left(err))
        case Right((draft, key, raw)) =>
          val now = Instant.now()
          val sid = DataSourceId(UUID.randomUUID().toString)
          dataSourceRepo
            .insertWithCredential(user, bigQuery.credentialRepo, raw, sid) { credentialId =>
              BigQuerySource(sid, request.name, user.id, now, now, draft.copy(credentialId = credentialId, clientEmail = key.clientEmail))
            }
            .flatMap { inserted =>
              cleaningUpOnFailure(inserted, user) {
                CreateSourceEnvelope.build(bigQuery, inserted.config, inserted, now, dataSourceRepo, user).map { response =>
                  audit(Some(inserted.id.value), user)
                  Right(response): Either[ServiceError, CreateSourceResponse]
                }
              }
            }
            .recover { case _: ConnectorCredentialEncryptionFailed => Left(ServiceError.InternalError("Secret storage is not configured on this server")) }
      }
    }

  private def draftWithKey(request: BigQueryInferRequest): Either[ServiceError, (BigQuerySourceConfig, ServiceAccountKey)] =
    validateBigQueryCreate(request.config).map { case (draft, key, _) => (draft.copy(clientEmail = key.clientEmail), key) }

  def inferBigQuery(request: BigQueryInferRequest, user: AuthenticatedUser): Future[Either[ServiceError, InferredSchemaResponse]] =
    whenOn(user) {
      draftWithKey(request) match {
        case Left(err) => Future.successful(Left(err))
        case Right((config, key)) =>
          bigQuery.inferSchemaWithKey(config, () => Future.successful(Right(key)), user.id).map {
            case Left(err)     => Left(SourceReadRefusal.connectorFailure(err))
            case Right(schema) => Right(toInferredSchema(schema))
          }
      }
    }

  def testBigQuery(request: BigQueryInferRequest, user: AuthenticatedUser): Future[Either[ServiceError, TestConnectionResponse]] =
    whenOn(user) {
      draftWithKey(request) match {
        case Left(err) => Future.successful(Left(err))
        case Right((config, key)) =>
          bigQuery.testWithKey(config, () => Future.successful(Right(key)), user.id).map {
            case Right(())  => Right(TestConnectionResponse(ok = true, error = None))
            case Left(err)  => Right(TestConnectionResponse(ok = false, error = Some(err)))
          }
      }
    }

  private[sources] def refreshBigQuery(source: BigQuerySource, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    if (bigQuery == null) unavailable
    else
      bigQuery.inferSchemaFor(source.config, source.ownerId).flatMap {
        case Left(err) => Future.successful(Left(SourceReadRefusal.connectorFailure(err)))
        case Right(schema) =>
          dataSourceRepo.upsertInferredSchema(source.id, SchemaInferenceFacade.toSchemaFields(schema), Instant.now(), user).map {
            case Some(ds) => Right(ds)
            case None     => Left(ServiceError.NotFound("Data source not found"))
          }
      }

  private[sources] def previewBigQuery(source: BigQuerySource): Future[Either[ServiceError, PreviewSourceResponse]] =
    if (bigQuery == null) unavailable
    else
      bigQuery.fetchInUnit(source.config, 10, source.ownerId, null).map {
        case Left(err)      => Left(SourceReadRefusal.namedConnectorFailure(err, source.name))
        case Right(outcome) => Right(PreviewSourceResponse(outcome.rows, Vector.empty))
      }
}
