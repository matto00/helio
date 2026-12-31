package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, DataSourceProtocol, DataSourceResponse, GcsSourceConfigPayload, PatchDataSourceRequest, RestApiConfigPayload, S3SourceConfigPayload, SqlSourceConfigPayload, UpdateDataSourceRequest}
import com.helio.domain.connectors.{BigQueryConnectorDriver, GcsConnectorDriver, RestApiConnectorDriver, S3ConnectorDriver, SchemaUnit, SqlRowsClaim, SqlSyncMessages, WeightedReadPool}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.{ColumnSettings, DataSourceRepository, DataSourceUpdateRefusal, SchemaScope}
import com.helio.services.ServiceError
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.features.FeatureFlags
import com.helio.services.audit.AuditService
import com.helio.services.auth.AuthRefusal
import com.helio.services.features.FeatureGate
import org.slf4j.LoggerFactory
import spray.json._

import java.net.InetAddress
import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal
import scala.util.Try

/** HEL-1907 (design.md D2-D5): the owner's config merge-patch of a REST, SQL, `gcs`, `s3`, `bigquery` or `snowflake` source (the last two
 *  are billed per read, so their edit never reads them: HEL-2321, [[WarehouseSourceConfigEdit]]).
 *
 *  The patch is overlaid on the STORED config (never on a client-supplied or redacted copy, so an unnamed key, a missing `pagination`
 *  and the SQL password all keep their stored values), decoded, and validated by the same rules create applies
 *  ([[SourceConfigValidation]]). The edit is written in ONE `dataSourceRepo.update` together with a rename. A data-shaping change (every
 *  change, for `gcs` and `s3`) then re-infers the schema exactly as create does, with NO type overrides (the types are re-detected); a fetch failure, or an exception
 *  inside inference, keeps the saved edit and the previous schema and is reported as `fetchError`. */
final class SourceConfigEditService(
    dataSourceRepo: DataSourceRepository,
    connector:      RestApiConnectorDriver,
    auditService:   AuditService,
    sqlResolveHost: String => Try[Array[InetAddress]],
    sqlIsBlocked:   (String, InetAddress) => Boolean,
    sqlRowsClaim:   SqlRowsClaim,
    // HEL-2227 D1: the one Sheets derivation (never null: a wiring with no connector repository fails a connector-backed REST edit closed).
    derivation:     SheetsRequestDerivation,
    // HEL-564: a `gcs` source's config edit is refused 403 FEATURE_OFF while `gcsSource` is off for the caller (rename stays allowed: it is not this route);
    // a `bigquery` source's likewise with `bigquerySource` (HEL-2252).
    featureGate:    FeatureGate = FeatureGate.Closed,
    // HEL-606: the rows pool a mode switch prices a stored delivery under (`null`: the shared pool).
    webhookRowsPool: WeightedReadPool = null,
    webhookBeforeModeWrite: DataSourceId => Unit = _ => (),
    // HEL-2316: the reads an edit of a `gcs` or `s3` source re-infers with; `null` answers such an edit as create does, "not configured".
    gcs: GcsConnectorDriver = null,
    s3: S3ConnectorDriver = null,
    // HEL-2321: what a `bigquery` edit describes the source with. A `snowflake` edit needs no driver: it sends nothing.
    bigQuery: BigQueryConnectorDriver = null
)(implicit ec: ExecutionContext) {
  import SourceConfigEditService._

  private val log = LoggerFactory.getLogger(classOf[SourceConfigEditService])

  private val storedLists    = new StoredSchemaLists(dataSourceRepo)
  private val webhookEdit    = new WebhookConfigEdit(dataSourceRepo, featureGate, webhookRowsPool, webhookBeforeModeWrite, recordAudit)
  private val sqlSettings    = new SqlSettingsEdit(dataSourceRepo, sqlResolveHost, sqlIsBlocked)

  def patch(id: DataSourceId, req: PatchDataSourceRequest, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, CreateSourceResponse]] =
    req.config match {
      case None => Future.successful(Left(ServiceError.BadRequest("config is required")))
      case Some(cfg) =>
        // The request-only check first, before the ownership lookup, so a blank name is the same 400 here as on a rename.
        DataSourceService.validateUpdate(UpdateDataSourceRequest(req.name)) match {
          case Left(err) => Future.successful(Left(err))
          case Right(()) =>
            dataSourceRepo.findByIdOwned(id, user).flatMap {
              case None => Future.successful(Left(ServiceError.NotFound("Data source not found")))
              case Some(source) if req.clearStoredRows.contains(true) && !source.isInstanceOf[SqlSource] =>
                Future.successful(Left(ServiceError.BadRequest(SqlSyncMessages.ClearNotSql)))
              // HEL-2252 / HEL-2321: a BigQuery source the same way: its flag first, then the edit.
              case Some(b: BigQuerySource) =>
                featureGate.require(FeatureFlags.BigQuerySource, user.id, AuthRefusal.BigQuerySourceOff).flatMap {
                  case Left(refusal) => Future.successful(Left(refusal))
                  case Right(())     => edited(b, req, cfg, user, unit)
                }
              // HEL-564 / HEL-568: the flag first, then the edit itself.
              case Some(g: GcsSource) =>
                featureGate.require(FeatureFlags.GcsSource, user.id, AuthRefusal.GcsSourceOff).flatMap {
                  case Left(refusal) => Future.successful(Left(refusal))
                  case Right(())     => edited(g, req, cfg, user, unit)
                }
              case Some(s: S3Source) =>
                featureGate.require(FeatureFlags.S3Source, user.id, AuthRefusal.S3SourceOff).flatMap {
                  case Left(refusal) => Future.successful(Left(refusal))
                  case Right(())     => edited(s, req, cfg, user, unit)
                }
              // HEL-542 / HEL-2321: the account, user, role and warehouse never change under the stored key.
              case Some(s: SnowflakeSource) =>
                featureGate.require(FeatureFlags.SnowflakeSource, user.id, AuthRefusal.SnowflakeSourceOff).flatMap {
                  case Left(refusal) => Future.successful(Left(refusal))
                  case Right(())     => edited(s, req, cfg, user, unit)
                }
              case Some(w: WebhookSource) => webhookEdit.patch(w, req.name.map(_.trim), cfg, user, unit)
              // HEL-2257: the flag first, then "create a new source": the channel is pinned at create.
              case Some(_: TwitchSource) =>
                featureGate.require(FeatureFlags.TwitchSource, user.id, AuthRefusal.TwitchSourceOff).map {
                  case Left(refusal) => Left(refusal)
                  case Right(())     => Left(ServiceError.BadRequest("A Twitch source's config cannot be edited; create a new source"))
                }
              case Some(source) => edited(source, req, cfg, user, unit)
            }
        }
    }

  private def edited(source: DataSource, req: PatchDataSourceRequest, cfg: JsObject, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, CreateSourceResponse]] =
    plan(source, req.name.map(_.trim).getOrElse(source.name), cfg, user).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(plan) =>
        (source, plan.updated) match {
          case (stored: SqlSource, next: SqlSource) => editedSql(stored, next, req, plan, user, unit)
          case _                                    => apply(plan, user, unit)
        }
    }

  /** HEL-2279 D8: an edit that can decide about stored rows takes [[SqlSettingsEdit]]; any other is the edit it always was. */
  private def editedSql(stored: SqlSource, next: SqlSource, req: PatchDataSourceRequest, plan: Plan, user: AuthenticatedUser,
                        unit: SchemaUnit): Future[Either[ServiceError, CreateSourceResponse]] = {
    val clear = req.clearStoredRows.contains(true)
    if (clear && !SqlSettingsEdit.changes(stored.config, next.config))
      Future.successful(Left(ServiceError.BadRequest(SqlSyncMessages.ClearWithoutChange)))
    else if (!SqlSettingsEdit.decidesRows(stored.config, next.config, clear)) apply(plan, user, unit)
    else
      sqlSettings.write(SqlSettingsEdit.Request(stored, req.name.map(_.trim), clear), next, user, unit.sqlRowsClaimOr(sqlRowsClaim)).flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right((saved, unreadable)) =>
          recordAudit(saved, plan.changed, user)
          reinfer(saved, next.updatedAt, user, unit, unreadable)
      }
  }

  private def plan(source: DataSource, newName: String, patch: JsObject, user: AuthenticatedUser): Future[Either[ServiceError, Plan]] = {
    val now = Instant.now()
    source match {
      case r: RestSource =>
        // Step 1 (request checks): key allowlist, overlay on the stored config, decode, the create rules. Then the Sheets rules (D2).
        ConfigMergePatch(patch, RestKeys, RestApiConfigPayload.fromDomain(r.config)).flatMap { case (payload, changed) =>
          SourceConfigValidation.rest(payload).left.map(ServiceError.BadRequest(_)).map(config => config -> changed)
        } match {
          case Left(err)                => Future.successful(Left(err))
          case Right((config, changed)) => planRest(r, newName, patch, config, changed, user, now)
        }
      case s: SqlSource =>
        Future.successful(ConfigMergePatch(patch, SqlKeys, SqlSourceConfigPayload.fromDomain(s.config)).flatMap { case (payload, changed) =>
          SourceConfigValidation.sql(payload, sqlResolveHost, sqlIsBlocked).map { config =>
            Plan(s.copy(name = newName, config = config, updatedAt = now), changed, changed.exists(ColumnSettings.shapes(s, _)), clearsWarning = false, namesTlsMode = patch.fields.contains("tlsMode"))
          }
        })
      case g: GcsSource =>
        Future.successful(ObjectSourceConfigEdit[GcsSourceConfigPayload, GcsSourceConfig](patch, ObjectSourceConfigEdit.Keys, g.config, GcsSourceConfigPayload.fromDomain, SourceConfigValidation.gcs,
          _.copy(credentialId = g.config.credentialId, clientEmail = g.config.clientEmail)).flatMap { case (config, changed) =>
          objectPlan(gcs, "Google Cloud Storage", g.copy(name = newName, config = config, updatedAt = now), changed)
        })
      case s: S3Source =>
        Future.successful(ObjectSourceConfigEdit[S3SourceConfigPayload, S3SourceConfig](patch, ObjectSourceConfigEdit.Keys, s.config, S3SourceConfigPayload.fromDomain, SourceConfigValidation.s3,
          _.copy(credentialId = s.config.credentialId)).flatMap { case (config, changed) =>
          objectPlan(s3, "Amazon S3", s.copy(name = newName, config = config, updatedAt = now), changed)
        })
      case b: BigQuerySource    => Future.successful(warehousePlan(WarehouseSourceConfigEdit.bigQuery(b.copy(updatedAt = now), newName, patch), user))
      case s: SnowflakeSource   => Future.successful(warehousePlan(WarehouseSourceConfigEdit.snowflake(s.copy(updatedAt = now), newName, patch), user))
      case _ => Future.successful(Left(ServiceError.BadRequest("config can only be edited on rest_api, sql, gcs, s3, bigquery, snowflake and webhook sources")))
    }
  }

  /** HEL-2321 D2: the one plan step of both billed kinds, with the caller and the changed keys in hand. Today an access token may make every
   *  edit a session may (as on a saved SQL query, HEL-1907). */
  private def warehousePlan(edit: Either[ServiceError, WarehouseSourceConfigEdit.Planned], user: AuthenticatedUser): Either[ServiceError, Plan] =
    edit.flatMap { planned =>
      if (planned.describe && bigQuery == null) Left(ServiceError.InternalError("The BigQuery connector is not configured on this server"))
      else Right(Plan(planned.updated, planned.changed, shaping = planned.describe, clearsWarning = false))
    }

  /** Every change of a `gcs` or `s3` config re-reads, `rowCap` included: the columns come from exactly the rows up to the cap. */
  private def objectPlan(driver: AnyRef, vendor: String, updated: DataSource, changed: Vector[String]): Either[ServiceError, Plan] =
    if (driver == null) Left(ServiceError.InternalError(s"The $vendor connector is not configured on this server"))
    else Right(Plan(updated, changed, shaping = changed.nonEmpty, clearsWarning = false))

  private def restPlan(r: RestSource, newName: String, config: RestApiConfig, changed: Vector[String], now: Instant): Plan =
    Plan(r.copy(name = newName, config = config, updatedAt = now), changed, changed.exists(ColumnSettings.shapes(r, _)), changed.exists(WarningKeys))

  /** HEL-2227 D2: a plain REST source is planned as before; a Sheets source is refused while the flag is off (on EVERY edit that passed step 1,
   *  before any parameter validation or derivation), and derived when the patch names `parameters` or a derived key. */
  private def planRest(r: RestSource, newName: String, patch: JsObject, config: RestApiConfig, changed: Vector[String], user: AuthenticatedUser, now: Instant): Future[Either[ServiceError, Plan]] =
    derivation.lookup(config, user).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(Some(c)) if GoogleSheetsSourceConfig.isSheetsConnector(c) =>
        derivation.requireFlag(user).map {
          case Left(refusal) => Left(refusal)
          case Right(())     => planSheets(r, newName, patch, config, changed, c, now)
        }
      case Right(_) => Future.successful(Right(restPlan(r, newName, config, changed, now)))
    }

  private def planSheets(r: RestSource, newName: String, patch: JsObject, config: RestApiConfig, changed: Vector[String], connector: Connector, now: Instant): Either[ServiceError, Plan] =
    if (!patch.fields.keys.exists(k => k == "parameters" || DerivedKeys(k)))
      Right(restPlan(r, newName, config, changed, now)) // tuning-only: the stored request is kept byte for byte
    else
      derivation.deriveFor(config, connector).flatMap { derived =>
        val merged  = payloadJson(config)
        val wanted  = payloadJson(derived)
        val stored  = payloadJson(r.config)
        patch.fields.keys.toVector.sorted.find(k => DerivedKeys(k) && merged.fields.get(k) != wanted.fields.get(k)) match {
          case Some(k) =>
            Left(ServiceError.BadRequest(s"$k is derived from parameters on a Google Sheets source; change spreadsheetId, tab or range instead"))
          case None =>
            // D3: the keys whose derived value differs from the stored one count as changed too, so a repair re-infers and is audited.
            val all = (changed ++ RestEditable.filter(k => wanted.fields.get(k) != stored.fields.get(k))).distinct.sorted
            Right(restPlan(r, newName, derived, all, now))
        }
      }

  private def payloadJson(config: RestApiConfig): JsObject = RestApiConfigPayload.fromDomain(config).toJson.asJsObject

  private def apply(plan: Plan, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, CreateSourceResponse]] =
    // HEL-2239 D6: an edit that cannot change the list answers with it, so it is claimed before anything is saved (a refusal saves nothing). One that
    // re-reads the source takes no claim here: the previous list is read only if the re-read saves no new one.
    (if (plan.shaping) Future.successful(Right(None))
     else storedLists.held(plan.updated, SchemaScope.Owned(user), unit).map(_.map(Some(_)))).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(held) =>
        dataSourceRepo.update(plan.updated, user).flatMap {
          case Left(DataSourceUpdateRefusal.NotFound) => Future.successful(Left(ServiceError.NotFound("Data source not found")))
          // HEL-2281: the request's own keys pick the answer. One that does not name `tlsMode` only carried the older value it read.
          case Left(DataSourceUpdateRefusal.TlsWeakenedByToken) =>
            Future.successful(Left(if (plan.namesTlsMode) ServiceError.Forbidden(TokenCannotTurnOffTlsMessage) else ServiceError.Conflict(SourceChangedMessage)))
          case Left(DataSourceUpdateRefusal.SyncSettingsMoved) => Future.successful(Left(ServiceError.Conflict(SourceChangedMessage)))
          case Right(updated) =>
            val saved = held.fold(updated)(h => DataSourceColumns.attach(updated, h.inferredSchema))
            recordAudit(saved, plan.changed, user)
            clearWarning(saved, plan).flatMap(_ => if (plan.shaping) reinfer(saved, plan.updated.updatedAt, user, unit) else Future.successful(Right(plain(saved))))
        }
    }

  /** The saved source with the list it had before the edit, for an answer whose re-read saved no new one. The inference's charge is given back first
   *  (its list is gone). Within the ordinary size this never fails; a wider list the pool has no room for says that the edit was saved. */
  private def previousList(saved: DataSource, user: AuthenticatedUser, unit: SchemaUnit): Future[DataSource] = {
    unit.releaseSchemaCharges()
    storedLists.held(saved, SchemaScope.Owned(user), unit).map {
      case Right(withColumns)                 => withColumns
      case Left(gone: ServiceError.NotFound)  => throw new PreviousListRefused(gone)
      case Left(_) => throw new PreviousListRefused(ServiceError.ServiceUnavailable(SavedButListUnavailableMessage, SourceReadLimits.BusyRetryAfterSeconds))
    }
  }

  private def plain(saved: DataSource): CreateSourceResponse = CreateSourceResponse(DataSourceResponse.fromDomain(saved, saved.inferredSchema), None, None)

  /** D5: a changed `pagination` or `rowCap` clears the stored paging warning and stamps the edit instant, so a read that finished BEFORE
   *  the edit cannot restore it even when written after. Two writes, not one transaction: a failure here only leaves a stale warning
   *  until the next run. */
  private def clearWarning(saved: DataSource, plan: Plan): Future[Unit] =
    if (!plan.clearsWarning) Future.unit
    else
      dataSourceRepo.applyPagingObservationsInternal(Seq(PagingObservation(saved.id, saved.name, None, plan.updated.updatedAt))).recover {
        case NonFatal(e) => log.warn(s"paging-warning clear failed for source ${saved.id.value}: ${e.getMessage}")
      }

  /** D3: the create path's own envelope, no overrides. A `Left` is already `fetchError`; an exception becomes one too. */
  private def reinfer(saved: DataSource, now: Instant, user: AuthenticatedUser, unit: SchemaUnit,
                      unreadable: Option[String] = None): Future[Either[ServiceError, CreateSourceResponse]] = {
    val previous = Some((about: DataSource) => previousList(about, user, unit))
    Future.unit.flatMap { _ =>
      saved match {
        case r: RestSource => CreateSourceEnvelope.buildRest(connector, r.config, r, now, dataSourceRepo, user, unit, previous = previous)
        case s: SqlSource if s.config.incremental =>
          CreateSourceEnvelope.buildSqlIncremental(s.config, s, now, dataSourceRepo, user, sqlResolveHost, sqlIsBlocked, unit.sqlRowsClaimOr(sqlRowsClaim), unreadable, previous)
            .map(_.response)
        case s: SqlSource  => CreateSourceEnvelope.buildSql(s.config, s, now, dataSourceRepo, user, sqlResolveHost, sqlIsBlocked, unit.sqlRowsClaimOr(sqlRowsClaim), previous)
        case g: GcsSource  => CreateSourceEnvelope.build(gcs, g.config, g, now, dataSourceRepo, user, previous = previous)
        case s: S3Source   => CreateSourceEnvelope.build(s3, s.config, s, now, dataSourceRepo, user, previous = previous)
        // HEL-2321: not create's inference, which runs the query and is billed.
        case b: BigQuerySource => CreateSourceEnvelope.buildFrom(bigQuery.describeFor(b.config, b.ownerId), b, now, dataSourceRepo, user, previous)
        case other        => Future.successful(plain(other))
      }
    }.recoverWith {
      case NonFatal(e) if !e.isInstanceOf[PreviousListRefused] =>
        log.warn(s"re-inference after a config edit failed for source ${saved.id.value}: ${e.getClass.getSimpleName}")
        previousList(saved, user, unit).map { kept =>
          CreateSourceResponse(DataSourceResponse.fromDomain(kept, kept.inferredSchema), None, Some("The source could not be read after the edit; the previous schema was kept"))
        }
    }.map(Right(_): Either[ServiceError, CreateSourceResponse]).recover { case refused: PreviousListRefused => Left(refused.error) }
  }

  /** Key NAMES only, never values (design.md D6). */
  private def recordAudit(saved: DataSource, changed: Vector[String], user: AuthenticatedUser): Unit =
    if (auditService != null)
      auditService.record(Some(user.id), user.tokenId, user.source, "data_source.update", "data_source", Some(saved.id.value), JsObject("changedKeys" -> JsArray(changed.map(JsString(_)))))
}

object SourceConfigEditService {
  private final case class Plan(updated: DataSource, changed: Vector[String], shaping: Boolean, clearsWarning: Boolean, namesTlsMode: Boolean = false)

  private[sources] val TokenCannotTurnOffTlsMessage: String =
    "Turning off TLS verification on a source that keeps its password needs a signed-in session, not an access token: change it in the app, in the source's settings"
  private[sources] val SourceChangedMessage: String = "This source changed while you were editing it: reload and try again"

  /** HEL-2239 D6: the answer to a saved edit whose column list cannot be held right now. */
  val SavedButListUnavailableMessage: String =
    "Your edit was saved, but the server is too busy to load this source's column list. Reload the source to see it."

  private final class PreviousListRefused(val error: ServiceError) extends RuntimeException(error.message)

  private[sources] val RestEditable: Set[String] =
    Set("pagination", "rateLimit", "rowCap", "maxResponseBytes", "endpoint", "method", "queryParams", "headers", "body", "bodyContentType", "rootSelector", "parameters", "rowShape")
  /** Fixed once the source exists: the connector and every SQL connection field (the password is never client-writable). */
  private val CreateOnly: Set[String]   = Set("connectorId", "url", "auth", "dialect", "host", "port", "database", "user", "password")
  private val NotNullable: Set[String]  = Set("endpoint", "method", "query")
  private val RestKeys                  = ConfigMergePatch.EditKeys(RestEditable, CreateOnly, NotNullable)
  private[sources] val SqlEditable: Set[String] = Set("rowCap", "query", "tlsMode", "syncMode", "cursorColumn")
  private val SqlKeys                   = ConfigMergePatch.EditKeys(SqlEditable, CreateOnly, NotNullable)
  private val WarningKeys: Set[String]  = Set("pagination", "rowCap")
  /** HEL-2227 D2: the keys `GoogleSheetsSourceConfig.normalize` derives; a Sheets source's edit may not set them to anything else. */
  private val DerivedKeys: Set[String]  =
    Set("endpoint", "method", "queryParams", "body", "bodyContentType", "rootSelector", "rowShape", "pagination", "rateLimit")

  /** The very formats create decodes its body with, so an edit can never read a config differently than create does. */
  private object Formats extends DataSourceProtocol
  private implicit val restFormat: RootJsonFormat[RestApiConfigPayload]  = Formats.restApiConfigPayloadFormat
  private implicit val sqlFormat: RootJsonFormat[SqlSourceConfigPayload] = Formats.sqlSourceConfigPayloadFormat
  private implicit val gcsFormat: RootJsonFormat[GcsSourceConfigPayload] = Formats.gcsSourceConfigPayloadFormat
  private implicit val s3Format: RootJsonFormat[S3SourceConfigPayload]   = Formats.s3SourceConfigPayloadFormat
}
