package com.helio.services.sources

import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import com.helio.services.features.FeatureGate
import com.helio.domain.connectors.{BigQueryConnectorDriver, GcsConnectorDriver, S3ConnectorDriver, SnowflakeConnectorDriver, TwitchConnectorDriver, ConnectorResolveContext, SchemaUnit, SqlConnectorDriver, SqlRowsClaim, WeightedReadPool}
import com.helio.domain.engine.{RequestNameLimits, SchemaField}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.api.protocols.sources.{CreateSourceRequest, CreateSourceResponse, RestApiConfigPayload, SqlCreateSourceRequest}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.twitch.TwitchGrantRepository
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import spray.json._

import java.net.InetAddress
import java.time.Instant
import java.util.UUID
import org.slf4j.LoggerFactory

import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success, Try}

/** Business logic for REST + SQL data sources.
 *
 *  CRUD for `/api/sources` plus connector preview / infer / refresh. CSV +
 *  Static live in [[DataSourceService]] (the route surfaces are also split
 *  along that boundary). Connector primitives (`RestApiConnectorDriver.fetch`,
 *  `SqlConnectorDriver.execute`) stay in `domain/`; the service just orchestrates.
 *
 *  Create/infer/refresh dispatch through each connector's `ConnectorDriver[Config].inferSchema`
 *  SPI method (HEL-449/HEL-473) rather than hand-rolling `execute`/`fetch` + inline inference;
 *  `SchemaInferenceFacade.toDataFields` is the single `InferredField` → `DataField` projection
 *  they all share. `preview*` is the one path that still calls `execute`/`fetch` directly — it
 *  needs raw rows for computed-field evaluation, not an inferred schema. */
final class SourceService(
    private[sources] val dataSourceRepo: DataSourceRepository,
    private[sources] val connector:      RestApiConnectorDriver,
    // HEL-477: nullable-optional wiring mirrors this file's other DI.
    auditService: AuditService = null,
    // HEL-822: nullable-optional wiring mirrors auditService above. Required only for the
    // legacy-`url` dual-support create path (task 1.2a), which synthesizes an implicit
    // Connector — a null connectorRepo degrades that one path to a curated 500 (task 1.2a
    // has no repository to persist the synthesized Connector through), never a silent no-op.
    connectorRepo: ConnectorRepository = null,
    // HEL-952 design.md Decision 4a: threaded to every SQL-path call this class makes
    // (`SqlConnectorDriver`/`CreateSourceEnvelope.build`/`ConnectionTest.run`) — real DNS/denylist
    // in production (never overridden by `Main.scala`); a test admits a known test hostname
    // without weakening the guard for any other host, mirroring `connector`'s own
    // instance-level resolveHost/isBlocked for REST.
    val sqlResolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    val sqlIsBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
    // HEL-2000 D2: the pool and budget every direct SQL read of this service claims its own request-bound unit from; production keeps the default.
    val sqlRowsClaim: SqlRowsClaim = SqlRowsClaim.default,
    // HEL-527: the BigQuery driver (it carries the credential repository the key is stored and read through); `null` degrades every BigQuery
    // method to a curated 500, never a source created without its key.
    private[sources] val bigQuery: BigQueryConnectorDriver = null,
    // HEL-2216 D4.4: a source create on a Sheets connector is refused with 403 FEATURE_OFF while the flag is off for the caller, before any row
    // is written. The default is closed (Sheets off), the shipped state; `ApiRoutes` passes the process's gate.
    private[sources] val featureGate: FeatureGate = FeatureGate.Closed,
    // HEL-564: the Cloud Storage driver (it carries the credential repository the key is stored and read through); `null` degrades every `gcs`
    // method to a curated 500, never a source created without its key.
    private[sources] val gcs: GcsConnectorDriver = null,
    // HEL-568: the S3 driver, likewise: `null` degrades every `s3` method to a curated 500.
    private[sources] val s3: S3ConnectorDriver = null,
    // HEL-604: the rows pool a webhook preview claims from; `null` is the instance's shared pool (a spec injects a full one).
    private[sources] val webhookRowsPool: WeightedReadPool = null,
    // HEL-606: between a mode switch's pricing and its write; only a spec injects one.
    webhookBeforeModeWrite: DataSourceId => Unit = _ => (),
    // HEL-2257: the Twitch driver and grant store, likewise `null` in fixtures that pass none.
    private[sources] val twitch: TwitchConnectorDriver = null,
    private[sources] val twitchGrants: TwitchGrantRepository = null,
    // HEL-542: the Snowflake driver, likewise: `null` degrades every `snowflake` method to a curated 500.
    private[sources] val snowflake: SnowflakeConnectorDriver = null
)(implicit private[sources] val ec: ExecutionContext)
    extends SourceInferTestOps
    with SourceRefreshPreviewOps
    with SourceBigQueryOps
    with SourceGcsOps
    with SourceS3Ops
    with SourceWebhookOps
    with SourceTwitchOps
    with SourceSnowflakeOps
    with SourceSqlSyncOps {

  private[sources] def audit(resourceId: Option[String], user: AuthenticatedUser, action: String = "data_source.create"): Unit =
    if (auditService != null)
      // HEL-477 design.md Decision 8: same data_source.create action as
      // DataSourceService's create variants — both produce the same
      // DataSource domain type.
      auditService.record(Some(user.id), user.tokenId, user.source, action, "data_source", resourceId, JsObject.empty)


  private val log = LoggerFactory.getLogger(classOf[SourceService])
  /** HEL-2227 D1: the one derivation of a Sheets source's request, shared by every caller (create, edit, infer, test, analyze-proposal). */
  private[services] val sheetsDerivation: SheetsRequestDerivation = new SheetsRequestDerivation(connectorRepo, featureGate)

  /** HEL-1907: the owner's config merge-patch over this service's own deps. */
  lazy val configEdit: SourceConfigEditService = new SourceConfigEditService(dataSourceRepo, connector, auditService, sqlResolveHost, sqlIsBlocked, sqlRowsClaim, sheetsDerivation, featureGate, webhookRowsPool, webhookBeforeModeWrite, gcs, s3, bigQuery)

  /** HEL-1475: lets `PipelineService` build its [[InlineSourceCleanup]] over the SAME connector repository this service
   *  synthesizes implicit Connectors through. */
  private[services] def connectorRepository: ConnectorRepository = connectorRepo

  /** HEL-1475: `body` runs after `dataSourceRepo.insert` committed and the new id has not reached any caller, so a
   *  failed Future leaves a row nothing can ever clean up. Deletes it (repository-level, as the user -- nothing can
   *  reference an id that was never returned) and re-raises the ORIGINAL failure; a cleanup failure is logged and
   *  never replaces it. A `Left`/`fetchError` result is a success, not a failure, and keeps the source. */
  private[sources] def cleaningUpOnFailure[T](inserted: DataSource, user: AuthenticatedUser)(body: => Future[T]): Future[T] =
    Future.unit.flatMap(_ => body).transformWith {
      case Success(value) => Future.successful(value)
      case Failure(ex) =>
        Future.unit.flatMap(_ => dataSourceRepo.delete(inserted.id, user)).transform { cleanup =>
          cleanup.failed.foreach(e => log.warn(s"create cleanup failed to delete source ${inserted.id.value}: ${e.getMessage}"))
          Failure(ex)
        }
    }

  /** HEL-1638: createSql's pre-insert checks (query shape, config shape, create-time egress), extracted so the propose-time
   *  dry run runs the SAME function `createSql` calls. Disallowed/Invalid are fatal, Unresolvable is tolerated (HEL-952
   *  design.md Decision 3); the connect-time guard remains the actual security boundary. */
  private[services] def validateSqlCreate(request: SqlCreateSourceRequest): Either[ServiceError, SqlSourceConfig] =
    SourceConfigValidation.sql(request.config, sqlResolveHost, sqlIsBlocked)

  def createSql(request: SqlCreateSourceRequest, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, CreateSourceResponse]] =
    createSqlWritten(request, user, unit).map(_.map(_.response))

  /** HEL-2238 D3: [[createSql]] that also hands back the column list the save wrote, beside the response. */
  def createSqlWritten(request: SqlCreateSourceRequest, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, CreateSourceEnvelope.Created]] =
    validateSqlCreate(request) match {
      case Left(err) =>
        Future.successful(Left(err))
      case Right(sqlConfig) =>
        val now = Instant.now()
        val source = SqlSource(
          id        = DataSourceId(UUID.randomUUID().toString),
          name      = request.name,
          ownerId   = user.id,
          createdAt = now,
          updatedAt = now,
          config    = sqlConfig
        )
        def saved(columns: SqlSource => Future[CreateSourceEnvelope.Created]): Future[Either[ServiceError, CreateSourceEnvelope.Created]] =
          dataSourceRepo.insert(source, user).flatMap { _ =>
            cleaningUpOnFailure(source, user) {
              columns(source).map { created =>
                audit(Some(source.id.value), user)
                Right(created)
              }
            }
          }
        if (sqlConfig.incremental) createIncrementalSql(source, now, user, unit)(saved)
        else saved(inserted =>
          CreateSourceEnvelope.buildSqlWritten(sqlConfig, inserted, now, dataSourceRepo, user, sqlResolveHost, sqlIsBlocked, unit.sqlRowsClaimOr(sqlRowsClaim)))
    }


  /** HEL-1638: createRest's pre-insert checks (auth reject, connectorId xor url, `toDomain`, `rejectBodyOnSafeMethod`,
   *  `checkConnectorKind`, `checkConnectorPending`) and the config build (url split + `queryParams` merge + `parameters`),
   *  extracted so `createRest` and the propose-time dry run share one function. Persists nothing. */
  private[services] def validateRestCreate(request: CreateSourceRequest, user: AuthenticatedUser): Future[Either[ServiceError, SourceService.RestCreatePlan]] =
    if (RequestNameLimits.problem(request.fieldOverrides.getOrElse(Vector.empty).map(_.name)).isDefined)
      Future.successful(Left(ServiceError.BadRequest(RequestNameLimits.Message))) // HEL-2221: before `.toMap` builds a hashed map of the override names
    else if (request.`type` != DataSourceKind.RestApi)
      Future.successful(Left(ServiceError.BadRequest(s"Expected type='${DataSourceKind.RestApi}', got '${request.`type`}'")))
    else if (request.config.auth.isDefined)
      Future.successful(Left(ServiceError.BadRequest("auth is not accepted on a REST source — auth lives on the referenced Connector")))
    else
      (request.config.connectorId, request.config.url) match {
        case (Some(_), Some(_)) =>
          Future.successful(Left(ServiceError.BadRequest("provide exactly one of connectorId or url")))
        case (None, None) =>
          Future.successful(Left(ServiceError.BadRequest("Missing required fields: connectorId or url")))
        case (Some(_), None) =>
          // HEL-826 design.md Decision 3 — belt-and-braces create-time UX check inside `SourceConfigValidation.rest`; the
          // authoritative guard lives at buildResolvedRequest/buildEphemeralRequest.
          SourceConfigValidation.rest(request.config) match {
            case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
            case Right(restConfig) => checkConnectorKind(restConfig.connectorId, user).flatMap {
              case Left(err) => Future.successful(Left(err))
              case Right(()) => checkConnectorPending(restConfig.connectorId, user).flatMap {
                case Left(err) => Future.successful(Left(err))
                case Right(()) => sheetsDerivation.derive(restConfig, user).map(_.map(config => SourceService.RestCreatePlan(config, implicitBaseUrl = None)))
              }
            }
          }
        case (None, Some(url)) =>
          // HEL-822 design.md Decision 1 (revised, round-2 CR4): a bare-`url` create synthesizes an implicit no-auth
          // Connector (persisted by `createRest`, built unpersisted by the dry run).
          if (connectorRepo == null)
            Future.successful(Left(ServiceError.BadRequest("REST sources require a Connector; legacy url-only create is unavailable")))
          else
            // HEL-826 evaluation-1.md cycle-2 CR1: the belt-and-braces rejectBodyOnSafeMethod check must run BEFORE
            // anything is persisted — otherwise a rejected GET+body request still persists an orphaned implicit Connector.
            RestApiConfig.rejectBodyOnSafeMethod(request.config.method.getOrElse("GET"), request.config.body)
              .flatMap(_ => RestApiConfigPayload.validateTuning(request.config))
              .flatMap(tuning => RestApiConfigPayload.validateRowShape(request.config).map(rowShape => (tuning, rowShape))) match {
              case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
              case Right(((pagination, rateLimit, rowCap, maxResponseBytes), rowShape)) =>
                val (baseUrl, endpoint, urlQueryParams) = RestSourceConnectorMigration.splitUrl(url)
                // HEL-844 design.md D6a: the pairs `splitUrl` pulled off the bare URL's own query string are carried
                // through (concatenated with any explicit `request.config.queryParams`).
                val urlAndConfigQueryParams =
                  QueryParams(urlQueryParams.pairs ++ request.config.queryParams.map(_.pairs).getOrElse(Vector.empty))
                val restConfig = RestApiConfig(
                  connectorId     = "",
                  endpoint        = endpoint,
                  method          = request.config.method.getOrElse("GET"),
                  queryParams     = urlAndConfigQueryParams,
                  headers         = request.config.headers.getOrElse(Map.empty),
                  body            = request.config.body,
                  bodyContentType = request.config.bodyContentType,
                  rootSelector    = request.config.rootSelector,
                  // HEL-983: the caller-supplied HEL-823 template values must reach the persisted source.
                  parameters      = request.config.parameters.getOrElse(Map.empty),
                  pagination      = pagination,
                  rateLimit       = rateLimit,
                  rowCap          = rowCap,
                  maxResponseBytes = maxResponseBytes,
                  rowShape        = rowShape
                )
                Future.successful(Right(SourceService.RestCreatePlan(restConfig, implicitBaseUrl = Some(baseUrl))))
            }
      }

  def createRest(request: CreateSourceRequest, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, CreateSourceResponse]] =
    createRestWritten(request, user, unit).map(_.map(_.response))

  /** HEL-2238 D3: [[createRest]] that also hands back the column list the save wrote, beside the response. */
  def createRestWritten(request: CreateSourceRequest, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, CreateSourceEnvelope.Created]] =
    validateRestCreate(request, user).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(SourceService.RestCreatePlan(restConfig, None)) => createRestWithConfig(request, restConfig, user, unit)
      case Right(SourceService.RestCreatePlan(planned, Some(baseUrl))) =>
        val (name, configJson, credentialPlaintext, credentialName) =
          ImplicitConnectorConfig.forLegacySource(s"Auto: ${request.name}", baseUrl, RestApiAuth.NoAuth)
        connectorRepo
          .create(
            ownerId             = user.id,
            name                = name,
            kind                = DataSourceKind.RestApi,
            baseUrl             = baseUrl,
            config              = configJson,
            credentialPlaintext = credentialPlaintext,
            credentialName      = credentialName
          )
          .flatMap { createdConnector =>
            // HEL-1475: the Connector is committed BEFORE the source insert, so any failure from here on (the insert
            // itself, or createRestWithConfig's own post-insert cleanup having already removed the source) must also
            // remove the Connector this call made. Source first, then Connector.
            Future.unit.flatMap(_ => createRestWithConfig(request, planned.copy(connectorId = createdConnector.id.value), user, unit)).transformWith {
              case Success(result) => Future.successful(result)
              case Failure(ex) =>
                new ImplicitConnectorCleanup(dataSourceRepo, connectorRepo)
                  .deleteIfUnadoptedImplicit(createdConnector.id, user, "createRest cleanup")
                  .transform(_ => Failure(ex))
            }
          }
    }


  /** HEL-1638: dry run of `createRest` for an inline REST root: its pre-insert checks, then `beforeFetch` (the C12 source-
   *  fetch budget; a `Left` refuses with no fetch), then the schema inferred through ONE request composition
   *  ([[RestApiConnectorDriver.inferSchemaForConnector]]) from the unpersisted Auto connector (url) or the owned connector
   *  (connectorId). Persists nothing. */
  def dryRunRestSchema(request: CreateSourceRequest, user: AuthenticatedUser, unit: SchemaUnit, beforeFetch: () => Either[ServiceError, Unit]): Future[Either[ServiceError, SourceService.InlineDryRunSchema]] =
    validateRestCreate(request, user).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(plan) =>
        beforeFetch() match {
          case Left(err) => Future.successful(Left(err))
          case Right(()) =>
            val resolved: Future[Option[(RestApiConfig, Connector, String)]] = plan.implicitBaseUrl match {
              case Some(baseUrl) =>
                val (name, configJson, credentialPlaintext, _) = ImplicitConnectorConfig.forLegacySource(s"Auto: ${request.name}", baseUrl, RestApiAuth.NoAuth)
                val now = Instant.now()
                val auto = Connector(ConnectorId(UUID.randomUUID().toString), user.id, name, DataSourceKind.RestApi, baseUrl, configJson, None, now, now)
                Future.successful(Some((plan.config.copy(connectorId = auto.id.value), auto, credentialPlaintext)))
              case None =>
                // The owned connector: `validateRestCreate` just proved it exists, is rest_api and not pending.
                connectorRepo.findByIdOwned(ConnectorId(plan.config.connectorId), user).map(_.map(c => (plan.config, c, "")))
            }
            resolved.flatMap {
              case None => Future.successful(Right(SourceService.InlineDryRunSchema(Vector.empty, Some("Connector not found"))))
              case Some((config, conn, credential)) =>
                (if (plan.implicitBaseUrl.isDefined) connector.inferSchemaForConnector(config, conn, credential, unit)
                 else connector.inferSchemaForResolvedConnector(config, conn, unit)).map {
                  case Left(err) => Right(SourceService.InlineDryRunSchema(Vector.empty, Some(err)))
                  case Right(schema) =>
                    Right(SourceService.InlineDryRunSchema(SchemaInferenceFacade.toSchemaFields(schema, request.fieldOverrides.getOrElse(Vector.empty).map(o => o.name -> o).toMap), None))
                }
            }
        }
    }

  /** HEL-1638: dry run of `createSql` for an inline SQL root: `validateSqlCreate`, `beforeFetch`, then the same
   *  `inferSchema` call `CreateSourceEnvelope.build` makes, projected through the same `toSchemaFields`. */
  def dryRunSqlSchema(request: SqlCreateSourceRequest, user: AuthenticatedUser, unit: SchemaUnit, beforeFetch: () => Either[ServiceError, Unit]): Future[Either[ServiceError, SourceService.InlineDryRunSchema]] =
    validateSqlCreate(request).flatMap(sqlConfig => beforeFetch().map(_ => sqlConfig)) match {
      case Left(err) => Future.successful(Left(err))
      case Right(sqlConfig) =>
        SqlConnectorDriver.inferSchema(sqlConfig, ConnectorResolveContext.Owned(user), sqlResolveHost, sqlIsBlocked, unit.sqlRowsClaimOr(sqlRowsClaim)).map {
          case Left(err)     => Right(SourceService.InlineDryRunSchema(Vector.empty, Some(err)))
          case Right(schema) => Right(SourceService.InlineDryRunSchema(SchemaInferenceFacade.toSchemaFields(schema), None))
        }
    }

  /** HEL-845 design.md Decision 2a: the create-time guarantee against binding a REST source to
   *  a non-`rest_api` Connector. Owner-scoped (`findByIdOwned`) so it cannot be used as an
   *  existence oracle for another tenant's Connector id. Decision 4: `connectorRepo == null`
   *  fails closed — a request carrying a `connectorId` is rejected rather than let through
   *  unchecked, so "the check didn't run" can never look like "the check passed". */
  private def checkConnectorKind(connectorId: String, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    if (connectorRepo == null)
      Future.successful(Left(ServiceError.BadRequest("REST sources require a Connector; the Connector service is unavailable")))
    else
      connectorRepo.findByIdOwned(ConnectorId(connectorId), user).map {
        case None => Left(ServiceError.BadRequest("Connector not found"))
        case Some(c) if c.kind != DataSourceKind.RestApi =>
          Left(ServiceError.BadRequest(
            s"Connector ${c.name} is a '${c.kind}' Connector; a REST source requires a '${DataSourceKind.RestApi}' Connector"
          ))
        case Some(_) => Right(())
      }

  /** HEL-955 design.md D4/task 3.2: a SEPARATE check from [[checkConnectorKind]] above --
   *  deliberately not folded in -- so a pending Connector of the correct kind is still refused
   *  at create time, independent of whether the kind guard is ever touched again. Owner-scoped
   *  via `findByIdOwned`, same as `checkConnectorKind`, so it cannot be used as an existence
   *  oracle for another tenant's Connector id. The `RestApiConnectorDriver.resolveConnector`
   *  guard remains authoritative (design.md D4) -- this is belt-and-braces at create time. */
  private def checkConnectorPending(connectorId: String, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    if (connectorRepo == null)
      Future.successful(Left(ServiceError.BadRequest("REST sources require a Connector; the Connector service is unavailable")))
    else
      connectorRepo.findByIdOwned(ConnectorId(connectorId), user).map {
        case Some(c) if c.isPending =>
          Left(ServiceError.BadRequest(
            s"Connector ${c.name} is pending completion; a human must supply its credential before it can be used"
          ))
        case _ => Right(())
      }

  private def createRestWithConfig(request: CreateSourceRequest, restConfig: RestApiConfig, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, CreateSourceEnvelope.Created]] = {
    val now = Instant.now()
    val source = RestSource(
      id        = DataSourceId(UUID.randomUUID().toString),
      name      = request.name,
      ownerId   = user.id,
      createdAt = now,
      updatedAt = now,
      config    = restConfig
    )
    dataSourceRepo.insert(source, user).flatMap { inserted =>
      cleaningUpOnFailure(inserted, user) {
        val overridesMap = request.fieldOverrides.getOrElse(Vector.empty).map(o => o.name -> o).toMap
        CreateSourceEnvelope.buildRestWritten(connector, restConfig, inserted, now, dataSourceRepo, user, unit, overridesMap).map { created =>
          audit(Some(inserted.id.value), user)
          Right(created)
        }
      }
    }
  }
}

object SourceService {
  /** HEL-1638: what `createRest` would persist, from its pre-insert checks. `implicitBaseUrl` is `Some` for a bare-`url`
   *  request (the config's `connectorId` is then a placeholder `""`: `createRest` persists the Auto connector and fills it
   *  in; the dry run builds the unpersisted equivalent from the same `ImplicitConnectorConfig.forLegacySource`). */
  private[services] final case class RestCreatePlan(config: RestApiConfig, implicitBaseUrl: Option[String])

  /** HEL-1638: the inline source's schema as `create*` would persist it, for the propose-time dry run. `schema` is empty
   *  and `fetchError` set when the fetch failed (apply keeps such a source with an empty schema). */
  final case class InlineDryRunSchema(schema: Vector[SchemaField], fetchError: Option[String])
}
