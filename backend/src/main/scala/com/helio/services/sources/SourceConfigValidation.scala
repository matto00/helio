package com.helio.services.sources

import com.helio.api.protocols.sources.{BigQuerySourceConfigPayload, GcsSourceConfigPayload, RestApiConfigPayload, S3SourceConfigPayload, SnowflakeSourceConfigPayload, SqlSourceConfigPayload}
import com.helio.domain.connectors.{BigQueryConnectorDriver, GcsConnectorDriver, ReadOnlySqlGuard, S3ConnectorDriver, SnowflakeConnectorDriver, SqlConnectorDriver, SqlCursorQuery, SqlSyncMessages}
import com.helio.domain.model.{BigQuerySourceConfig, GcsSourceConfig, RestApiConfig, S3SourceConfig, SnowflakeSourceConfig, SqlSourceConfig}
import com.helio.services.ServiceError

import java.net.InetAddress
import scala.util.Try

/** HEL-1907 (design.md D2.6): the config rules source CREATE applies, as functions that both `SourceService.validateRestCreate` /
 *  `validateSqlCreate` (and the `gcs`/`s3` create checks) and `SourceConfigEditService` call, so an edit can never be validated more loosely (or more strictly) than a create.
 *  The rule bodies moved here unchanged from `SourceService`. Connector-existence checks stay in `SourceService`: the connector is
 *  create-only, so an edit never has a new one to check. */
object SourceConfigValidation {

  /** A REST config's pure rules: `RestApiConfigPayload.toDomain` (connector id shape, pagination, rate limit, row cap, body limit) and
   *  HEL-826 design.md Decision 3's belt-and-braces body-on-safe-method check. */
  def rest(payload: RestApiConfigPayload): Either[String, RestApiConfig] =
    RestApiConfigPayload.toDomain(payload).flatMap(c => RestApiConfig.rejectBodyOnSafeMethod(c.method, c.body).map(_ => c))

  /** A `gcs` config's rules that need no key: bucket, object path, match, format and row cap. The credential link and the key's identity are
   *  left empty for the caller to fill. */
  def gcs(payload: GcsSourceConfigPayload): Either[String, GcsSourceConfig] =
    GcsSourceConfigPayload.draftConfig(payload).flatMap(c => GcsConnectorDriver.validateConfig(c).map(_ => c))

  /** [[gcs]] for `s3`, which also checks the region and returns the endpoint in its stored, canonical form. */
  def s3(payload: S3SourceConfigPayload): Either[String, S3SourceConfig] =
    for {
      draft     <- S3SourceConfigPayload.draftConfig(payload)
      canonical <- draft.endpoint.fold[Either[String, Option[String]]](Right(None))(e => S3ConnectorDriver.validateEndpoint(e).map(Some(_)))
      config     = draft.copy(endpoint = canonical)
      _         <- S3ConnectorDriver.validateConfig(config)
    } yield config

  /** A `bigquery` config's rules that need no key: row cap, exactly one of a query or a table, identifiers and the read-only query guard. */
  def bigQuery(payload: BigQuerySourceConfigPayload): Either[String, BigQuerySourceConfig] =
    BigQuerySourceConfigPayload.draftConfig(payload).flatMap(c => BigQueryConnectorDriver.validateConfig(c).map(_ => c))

  /** [[bigQuery]] for `snowflake`: required fields and row cap, then `beforeRules` (create's missing-key refusal comes before a bad value's),
   *  then the account, the names and the read-only query guard. */
  def snowflake[A](payload: SnowflakeSourceConfigPayload, beforeRules: => Either[String, A]): Either[String, (SnowflakeSourceConfig, A)] =
    for {
      draft  <- SnowflakeSourceConfigPayload.draftConfig(payload)
      before <- beforeRules
      _      <- SnowflakeConnectorDriver.validateConfig(draft)
    } yield (draft, before)

  /** HEL-2279 D1: an `incremental` source names its column and has a query that can be read in parts; a `replace` source names none.
   *  Not part of `toDomainChecked`: inferring columns comes before picking one. */
  private def sqlSync(config: SqlSourceConfig): Either[String, SqlSourceConfig] =
    if (!config.incremental) config.cursorColumn.fold[Either[String, SqlSourceConfig]](Right(config))(_ => Left(SqlSyncMessages.ColumnWithoutMode))
    else if (config.cursorColumn.forall(_.trim.isEmpty)) Left(SqlSyncMessages.NoColumn)
    else SqlCursorQuery.parse(config.query, config.dialect).map(_ => config)

  /** HEL-1638 / HEL-952: a SQL config's pre-write checks (row cap, read-only query, config shape, create-time egress). Disallowed/Invalid
   *  are fatal, Unresolvable is tolerated (HEL-952 design.md Decision 3); the connect-time guard remains the actual security boundary. */
  def sql(
      payload:     SqlSourceConfigPayload,
      resolveHost: String => Try[Array[InetAddress]],
      isBlocked:   (String, InetAddress) => Boolean
  ): Either[ServiceError, SqlSourceConfig] =
    SqlSourceConfigPayload.toDomainChecked(payload).flatMap(sqlConfig =>
      ReadOnlySqlGuard.check(sqlConfig.query, sqlConfig.dialect).flatMap(_ => SqlConnectorDriver.validateConfigShape(sqlConfig)).flatMap(_ => sqlSync(sqlConfig)))
      .left.map(ServiceError.BadRequest(_))
      .flatMap(sqlConfig => SqlConnectorDriver.checkConfigEgress(sqlConfig, resolveHost, isBlocked, failOnUnresolvable = false).left.map(ServiceError.BadRequest(_)).map(_ => sqlConfig))
}
