package com.helio.services.assistant

import com.helio.api.protocols.sources.{RestApiConfigPayload, SqlSourceConfigPayload}
import com.helio.domain.model.AuthenticatedUser
import org.slf4j.LoggerFactory

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** The hosts a turn's `test_connection` may reach: what the user typed this conversation, and what they own. */
final case class ApprovedHosts(typed: Set[HostKey], saved: SavedHosts) {
  def contains(key: HostKey): Boolean = typed.contains(key) || saved.keys.contains(key)
}

/** The per-turn approved set. Typed hosts are fixed before the loop starts; the saved set is loaded on the FIRST
 *  `test_connection` of the turn and memoised, so concurrent same-hop calls share one load and a turn that never
 *  tests a connection reads nothing. A lookup failure fails closed: the saved set is empty (typed hosts still work). */
final class TurnApprovedHosts(typed: Set[HostKey], lookup: SavedHostLookup, user: AuthenticatedUser) {

  private val log = LoggerFactory.getLogger(getClass)

  private lazy val saved: Future[SavedHosts] =
    Try(lookup.load(user)).fold(Future.failed, identity).recover { case e =>
      // Class name only: a stored source row carries a SQL password and must never reach a log line.
      log.warn("assistant saved-host lookup failed ({}); only typed hosts are approved this turn", e.getClass.getSimpleName)
      SavedHosts.Empty
    }(ExecutionContext.parasitic)

  def approved(implicit ec: ExecutionContext): Future[ApprovedHosts] = saved.map(s => ApprovedHosts(typed, s))
}

/** HEL-1862 design D1-D3: admit or refuse a decoded `test_connection` config BEFORE `SourceService.testRest`/`testSql`.
 *  A refusal is a `Left` the executor returns as an error tool_result; it never names a path, query, header, body,
 *  secret or database. */
object AssistantConnectionGate {

  val RefusalPrefix: String = "test_connection refused:"

  def checkRest(config: RestApiConfigPayload, approved: ApprovedHosts): Either[String, Unit] =
    restDecision(config, approved).left.map(refuse)

  def checkSql(config: SqlSourceConfigPayload, approved: ApprovedHosts): Either[String, Unit] =
    sqlDecision(config, approved).left.map(refuse)

  /** HEL-2007: the host DECISION alone, shared with the refinement gate so the Host-header, connector-ownership, `connectorId` +
   *  `url` and port-range rules live in one place. `Left` carries the refused target (`None` when it has no usable host key). */
  private[services] def restDecision(config: RestApiConfigPayload, approved: ApprovedHosts): Either[Option[HostKey], Unit] = {
    val hasHostHeader = config.headers.exists(_.keys.exists(_.equalsIgnoreCase("host")))
    (config.connectorId, config.url) match {
      case (Some(id), None) =>
        val own = Try(UUID.fromString(id.trim)).toOption.exists(approved.saved.ownedConnectorIds.contains)
        if (own && !hasHostHeader) Right(()) else Left(None)
      case (None, Some(url)) =>
        val key = HostKey.fromRestUrl(url)
        if (!hasHostHeader && key.exists(approved.contains)) Right(()) else Left(key)
      case (Some(_), Some(_)) => Left(None)
      // No target at all: nothing is contacted, the service answers with its own validation error.
      case (None, None) => Right(())
    }
  }

  private[services] def sqlDecision(config: SqlSourceConfigPayload, approved: ApprovedHosts): Either[Option[HostKey], Unit] = {
    val key =
      if (config.port < 1 || config.port > 65535) None
      else HostKey.sqlHost(config.host).map(HostKey(_, config.port))
    if (key.exists(approved.contains)) Right(()) else Left(key)
  }

  private def refuse(target: Option[HostKey]): String =
    s"$RefusalPrefix ${target.map(_.display).getOrElse("an unrecognised host")} is not a host of the user's saved sources " +
      "or connectors, and the user has not typed it in this conversation. Do not retry it. Ask the user whether they " +
      "want to use it, and to paste the URL themselves if so."
}
