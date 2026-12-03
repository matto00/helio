package com.helio.services.sources

import com.helio.api.protocols.sources.{RestApiConfigPayload, SqlSourceConfigPayload}
import com.helio.domain.connectors.{ReadOnlySqlGuard, SqlConnectorDriver}
import com.helio.domain.model.{RestApiConfig, SqlSourceConfig}
import com.helio.services.ServiceError

import java.net.InetAddress
import scala.util.Try

/** HEL-1907 (design.md D2.6): the config rules source CREATE applies, as functions that both `SourceService.validateRestCreate` /
 *  `validateSqlCreate` and `SourceConfigEditService` call, so an edit can never be validated more loosely (or more strictly) than a create.
 *  The rule bodies moved here unchanged from `SourceService`. Connector-existence checks stay in `SourceService`: the connector is
 *  create-only, so an edit never has a new one to check. */
object SourceConfigValidation {

  /** A REST config's pure rules: `RestApiConfigPayload.toDomain` (connector id shape, pagination, rate limit, row cap, body limit) and
   *  HEL-826 design.md Decision 3's belt-and-braces body-on-safe-method check. */
  def rest(payload: RestApiConfigPayload): Either[String, RestApiConfig] =
    RestApiConfigPayload.toDomain(payload).flatMap(c => RestApiConfig.rejectBodyOnSafeMethod(c.method, c.body).map(_ => c))

  /** HEL-1638 / HEL-952: a SQL config's pre-write checks (row cap, read-only query, config shape, create-time egress). Disallowed/Invalid
   *  are fatal, Unresolvable is tolerated (HEL-952 design.md Decision 3); the connect-time guard remains the actual security boundary. */
  def sql(
      payload:     SqlSourceConfigPayload,
      resolveHost: String => Try[Array[InetAddress]],
      isBlocked:   (String, InetAddress) => Boolean
  ): Either[ServiceError, SqlSourceConfig] =
    SqlSourceConfigPayload.toDomainChecked(payload).flatMap(sqlConfig =>
      ReadOnlySqlGuard.check(sqlConfig.query, sqlConfig.dialect).flatMap(_ => SqlConnectorDriver.validateConfigShape(sqlConfig)).map(_ => sqlConfig))
      .left.map(ServiceError.BadRequest(_))
      .flatMap(sqlConfig => SqlConnectorDriver.checkConfigEgress(sqlConfig, resolveHost, isBlocked, failOnUnresolvable = false).left.map(ServiceError.BadRequest(_)).map(_ => sqlConfig))
}
