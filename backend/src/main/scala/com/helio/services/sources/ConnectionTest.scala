package com.helio.services.sources

import com.helio.api.protocols.sources.TestConnectionResponse
import com.helio.domain.connectors.{ConnectionTestFailure, ConnectorDriver, ConnectorResolveContext, RemoteErrorText}
import org.slf4j.LoggerFactory

import java.net.InetAddress
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** Shared connection-test envelope construction (HEL-480), the third sibling alongside
 *  `CreateSourceEnvelope`/`SchemaInferenceFacade` — generic over any `ConnectorDriver[Config]`
 *  implementation (HEL-449's SPI) so a connector gets a correct `TestConnectionResponse` by
 *  construction, with no per-connector envelope logic needed. Lives in `services/`, not `domain/`,
 *  matching its two siblings' layering rationale (depends on nothing api/infra-specific beyond the
 *  wire response type). */
object ConnectionTest {

  private val log = LoggerFactory.getLogger(ConnectionTest.getClass)

  private val Markup = "<[A-Za-z/!]".r

  /** HEL-1025: the last guard of a REST test message. A curated or readable message passes unchanged; one with markup or longer
   *  than `RemoteErrorText.MaxCodePoints` (a raw body that slipped through) becomes the generic line, the original logged at warn
   *  as a bounded, markup-free excerpt. REST only: SQL messages never pass through here. */
  def restUserFacing(err: String): String =
    if (Markup.findFirstIn(err).isEmpty && err.codePointCount(0, err.length) <= RemoteErrorText.MaxCodePoints) err
    else {
      log.warn(s"""REST connection test message replaced by the generic line: excerpt="${ConnectionTestFailure.excerptOf(err)}"""")
      ConnectionTestFailure.GenericMessage
    }

  /** Calls `connector.testConnection(config)` and maps its `Either[String, Unit]` result to a
   *  `TestConnectionResponse`: `Right(())` becomes `ok = true, error = None`; `Left(err)` forwards
   *  `err` unmodified into `error` (no re-wrapping — HEL-311 curation already happened inside the
   *  connector's `testConnection`) with `ok = false`. This result is always the `Right` side of the
   *  caller's `ServiceError` channel — a connector-level test failure is a domain outcome, not an
   *  HTTP error (design.md Decision 1). */
  def run[Config](
      connector: ConnectorDriver[Config],
      config: Config,
      resolveContext: ConnectorResolveContext,
      // HEL-952 design.md Decision 4a (round-3 CR2): forwarded to `connector.testConnection` —
      // without this a SourceService-level override never reaches `SqlConnectorDriver.connect`.
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[TestConnectionResponse] =
    connector.testConnection(config, resolveContext, resolveHost, isBlocked).map {
      case Right(())  => TestConnectionResponse(ok = true, error = None)
      case Left(err)  => TestConnectionResponse(ok = false, error = Some(err))
    }
}
