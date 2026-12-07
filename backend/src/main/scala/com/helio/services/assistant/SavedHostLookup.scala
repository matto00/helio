package com.helio.services.assistant

import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceHostProjection}
import spray.json._

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-1862 design D4: what the caller OWNS: connector ids (a `connectorId` call is admitted only for one of these)
 *  and the host keys of their connectors, `rest_api` sources and `sql` sources. */
final case class SavedHosts(ownedConnectorIds: Set[UUID], keys: Set[HostKey])

object SavedHosts {
  val Empty: SavedHosts = SavedHosts(Set.empty, Set.empty)
}

/** Loads [[SavedHosts]] for a caller. A failure is the caller's to handle (the gate fails closed). */
trait SavedHostLookup {
  def load(user: AuthenticatedUser): Future[SavedHosts]
}

object SavedHostLookup {

  /** Fail-closed default for a construction site that wires no lookup: nothing is saved. */
  val Empty: SavedHostLookup = fixed(SavedHosts.Empty)

  def fixed(saved: SavedHosts): SavedHostLookup = new SavedHostLookup {
    def load(user: AuthenticatedUser): Future[SavedHosts] = Future.successful(saved)
  }
}

/** The production lookup: every connector the caller owns (unpaged, owner-filtered) plus the `rest_api`/`sql` source
 *  configs from the owner-scoped projection. A stored config is never logged: it can carry a SQL password. */
final class RepositorySavedHostLookup(connectors: ConnectorRepository, projection: DataSourceHostProjection)(implicit ec: ExecutionContext)
    extends SavedHostLookup {

  def load(user: AuthenticatedUser): Future[SavedHosts] = {
    val owned   = connectors.findAll(user)
    val sources = projection.findHostConfigs(user.id)
    for {
      cs <- owned
      ss <- sources
    } yield {
      val connectorIds = cs.flatMap(c => Try(UUID.fromString(c.id.value)).toOption).toSet
      val connectorKeys = cs.flatMap(c => HostKey.fromRestUrl(c.baseUrl))
      SavedHosts(connectorIds, (connectorKeys ++ ss.flatMap(s => sourceKey(s.sourceType, s.config))).toSet)
    }
  }

  private def sourceKey(sourceType: String, config: String): Option[HostKey] =
    Try(config.parseJson).toOption.collect { case o: JsObject => o }.flatMap { obj =>
      sourceType match {
        case "rest_api" => obj.fields.get("url").collect { case JsString(u) => u }.flatMap(HostKey.fromRestUrl)
        case "sql" =>
          for {
            host <- obj.fields.get("host").collect { case JsString(h) => h }.flatMap(HostKey.sqlHost)
            port <- obj.fields.get("port").collect { case JsNumber(n) if n.isValidInt => n.toInt }.filter(p => p >= 1 && p <= 65535)
          } yield HostKey(host, port)
        case _ => None
      }
    }
}
