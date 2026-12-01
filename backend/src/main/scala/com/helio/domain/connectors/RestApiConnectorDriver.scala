package com.helio.domain.connectors

import com.helio.domain.engine.SchemaInferenceEngine
import com.helio.domain.model.{Connector, ConnectorId, DataSourceKind, EphemeralRestConfig, InferredSchema, RestApiConfig}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.stream.Materializer
import org.slf4j.LoggerFactory
import spray.json._

import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import java.net.InetAddress
import scala.util.Try

/** Dependency-free companion object — see design.md Decision 1. `RestApiConnectorDriver` (the class)
 *  requires an `ActorSystem` to construct, so its `ConnectorMetadata` value lives here instead,
 *  reachable from `ConnectorRegistry`/`DataSourceKind.All`'s static call sites without
 *  constructing an instance. */
object RestApiConnectorDriver {
  val metadata: ConnectorMetadata = ConnectorMetadata(
    kind = "rest_api",
    displayName = "REST API",
    supportsIncremental = false,
    authKind = "configurable",
    // HEL-822 design.md Decision 10: advertises the primary (new) required field.
    // The legacy bare-`url` alternative is dual-supported (design.md Decision 1) but not
    // also listed here — a "required fields" list describing two mutually-exclusive
    // alternatives would mislead a client trying to satisfy it.
    requiredFields = Vector(
      ConnectorFieldDescriptor(name = "connectorId", label = "Connector", secret = false)
    )
  )
}

class RestApiConnectorDriver(
    // Kept as the FIRST positional param (task 8.3) — matches the pre-HEL-822 single-param
    // constructor shape so every existing `new RestApiConnectorDriver(Some(fn))`
    // fetchOverride-based test construction keeps compiling unchanged.
    fetchOverride: Option[RestApiConfig => Future[Either[String, JsValue]]] = None,
    connectorRepoOpt: Option[ConnectorRepository] = None,
    credentialRepoOpt: Option[ConnectorCredentialRepository] = None,
    // HEL-879 design.md Decision 2/5: appended LAST so every existing
    // positional construction (~20 fetchOverride-based test fixtures) keeps
    // compiling unchanged. Real defaults are wired at the sole production
    // construction site, `Main.scala`; a test builds its own driver with an
    // `isBlocked` keyed on a known-safe hostname (never widening a class).
    resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
    // HEL-1013: injectable so a test can lower the 120 s paging deadline.
    pagingTotalTimeout: FiniteDuration = RestPagination.TotalTimeout
)(implicit system: ActorSystem[_])
    extends ConnectorDriver[RestApiConfig] {

  private val log = LoggerFactory.getLogger(getClass)

  override val metadata: ConnectorMetadata = RestApiConnectorDriver.metadata

  private implicit val ec: ExecutionContext = system.executionContext
  private implicit val mat: Materializer    = Materializer(system)

  private val issuer = new RestRequestIssuer(resolveHost, isBlocked)

  /** Resolves `config.connectorId` per `resolveContext` (design.md Decision 11): `Owned`
   *  scopes to the caller (`findByIdOwned`), `Internal` bypasses ownership
   *  (`findByIdInternal`) — used only by the pipeline-execution path. A missing
   *  `connectorRepoOpt` (test fixtures that never wire one) or an unresolved id both
   *  produce the same curated `Left`, never a raw exception (task 2.3). */
  private def resolveConnector(connectorId: String, resolveContext: ConnectorResolveContext): Future[Either[String, Connector]] =
    connectorRepoOpt match {
      case None => Future.successful(Left("Connector not found"))
      case Some(repo) =>
        val found = resolveContext match {
          case ConnectorResolveContext.Owned(user) => repo.findByIdOwned(ConnectorId(connectorId), user)
          case ConnectorResolveContext.Internal     => repo.findByIdInternal(ConnectorId(connectorId))
        }
        found.map {
          // HEL-845 design.md Decision 2b: rejected here, before any URI composition or
          // credential decryption downstream in buildResolvedRequest -- the only guard reachable
          // for a mismatched row that already exists (create-time checks in SourceService cannot
          // reach a row created before this change, or via a caller that bypasses it). Curated:
          // names neither the Connector's id, baseUrl, nor credential material.
          case Some(c) if c.kind != DataSourceKind.RestApi =>
            Left(s"Connector ${c.name} is a '${c.kind}' Connector; a REST source requires a '${DataSourceKind.RestApi}' Connector")
          // HEL-955 design.md D4: the authoritative pending guard -- beside the existing kind
          // guard, before URI composition and before any `decryptForUse` call, on BOTH the
          // Owned and Internal branches (this method is the single funnel for both). Curated:
          // names neither the completion token nor any credential material.
          case Some(c) if c.isPending =>
            Left(s"Connector ${c.name} is pending completion; a human must supply its credential before it can be used")
          case Some(c) => Right(c)
          // HEL-311: curated, never leaks the raw id or an internal message (task 2.3).
          case None    => Left("Connector not found")
        }
    }

  /** Joins `baseUrl` and `endpoint` without naive string concatenation (see [[RestRequestComposer.joinUrl]]); public here
   *  because `RestSourceConnectorMigration` round-trips its URL split through this same join. */
  def joinUrl(baseUrl: String, endpoint: String): String = RestRequestComposer.joinUrl(baseUrl, endpoint)

  /** The decrypted credential value for `connector` (`Left` when absent). Shared by [[buildResolvedRequest]] and the
   *  HEL-1638 dry run's owned-connector path. */
  private def credentialFor(connector: Connector): Future[Either[String, String]] =
    (credentialRepoOpt, connector.credentialId) match {
      case (_, None) =>
        // HEL-955: unreachable in practice -- resolveConnector above already rejects a
        // pending Connector -- but kept as a defensive, curated fail-closed branch rather
        // than a `.get` that could throw, so a future refactor of resolveConnector cannot
        // silently reopen a decrypt-of-nothing path.
        Future.successful(Left("Connector credential not found"): Either[String, String])
      case (None, Some(_)) => Future.successful(Right(""): Either[String, String])
      case (Some(credRepo), Some(credentialId)) =>
        credRepo.decryptForUse(credentialId, connector.ownerId).map {
          case Some(plaintext) => Right(plaintext)
          case None            => Left("Connector credential not found")
        }
    }

  /** Builds the full request for a Connector-resolved `RestApiConfig`: resolves `connectorId`
   *  → `Connector`, decrypts its credential, composes `baseUrl` + `endpoint` via `joinUrl` +
   *  `queryParams` + merged headers (source wins on collision, Decision 4), applies auth per
   *  the Connector's `ConnectorAuthShape`.
   *
   *  HEL-823: `endpoint`/`queryParams` values/`headers` values are resolved against
   *  `config.parameters` via `TemplateInterpolator` before being used — a `Left` (unresolved
   *  variable or a header failing the post-substitution CRLF guard) short-circuits BEFORE any
   *  `HttpRequest` is built, so no request is ever issued with an unresolved/hostile template.
   *  `credentialValue` (decrypted below) is deliberately never merged into the map passed to
   *  `TemplateInterpolator` (design.md Decision 4) — it is used only by
   *  `buildAuthHeaders`/`injectAuthQueryParam`, so it is structurally unreachable by name from
   *  a template, regardless of what a `parameters` key is named. */
  private def buildResolvedRequest(config: RestApiConfig, resolveContext: ConnectorResolveContext): Future[Either[String, HttpRequest]] =
    resolveConnector(config.connectorId, resolveContext).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(connector) =>
        credentialFor(connector).map {
          case Left(err)              => Left(err)
          case Right(credentialValue) => RestRequestComposer.composeRequest(config, connector, credentialValue)
        }
    }


  /** The raw body of ONE request, whether or not `config.pagination` is set (only the run path pages, see
   *  the run-path `fetch` overload taking `maxRows`). */
  def fetch(config: RestApiConfig, resolveContext: ConnectorResolveContext): Future[Either[String, JsValue]] =
    fetchOverride.fold(fetchFirstPage(config, resolveContext).map(_.map(_.json)))(fn => fn(config))

  /** HEL-1013 D8: the first (only) request of a source, body and headers, for every non-paging caller. */
  private def fetchFirstPage(config: RestApiConfig, resolveContext: ConnectorResolveContext): Future[Either[String, PageResponse]] =
    buildResolvedRequest(config, resolveContext).flatMap {
      case Left(err)      => Future.successful(Left(err))
      case Right(request) => issuer.issuePage(request)
    }

  /** HEL-826 design.md Decision 1 — `rootSelector = None` is byte-identical to pre-change
   *  behavior (the existing 3-way match, untouched). `Some(path)` walks `JsObject` fields
   *  only, dot-separated, then applies the SAME 3-way match to whatever is found at the end
   *  of the walk. A missing key or a non-object encountered mid-walk yields `Vector.empty`
   *  (curated-empty, not a 500) plus a server-side warn log — HEL-599 owns the real
   *  user-facing error envelope. */
  def toRows(json: JsValue, rootSelector: Option[String] = None): Vector[JsValue] =
    toRowsEither(json, rootSelector).getOrElse(Vector.empty)

  /** HEL-599 design.md D5: the curated-error counterpart of [[toRows]]. `rootSelector = None` is
   *  the byte-identical unset path — `toRows` is kept as a thin wrapper over this so that
   *  "unset selector is byte-identical to today" is verifiable against an unchanged function
   *  (task 4.3). `Left` fires ONLY when a selector was supplied and the walk failed (a missing
   *  segment, or descending through a non-object) — every other outcome, including a genuinely
   *  empty array, is `Right`; conflating "selector broken" with "selector matched nothing" would
   *  defeat the whole point of this criterion. The curated message names the selector and the
   *  failing segment only — no response body, no header, no credential (HEL-311 convention). */
  def toRowsEither(json: JsValue, rootSelector: Option[String] = None): Either[String, Vector[JsValue]] = {
    val target: Either[String, JsValue] = rootSelector match {
      case None       => Right(json)
      case Some(path) =>
        val segments = path.split("\\.").toVector
        segments.foldLeft[Either[String, JsValue]](Right(json)) {
          case (Right(obj: JsObject), segment) =>
            obj.fields.get(segment) match {
              case Some(next) => Right(next)
              case None =>
                log.warn(s"REST source rootSelector '$path' did not match the response shape; yielding zero rows")
                Left(s"rootSelector '$path' not found: no field '$segment'")
            }
          case (Right(_), segment) =>
            log.warn(s"REST source rootSelector '$path' did not match the response shape; yielding zero rows")
            Left(s"rootSelector '$path' not found: '$segment' is not an object")
          case (left @ Left(_), _) => left
        }
    }
    target.map {
      case JsArray(elements) => elements.toVector
      case obj: JsObject     => Vector(obj)
      case other             => Vector(other)
    }
  }


  /** Issues the same request/auth/header pipeline as `fetch`, but only inspects the response
   *  status — never calls `parseJson` on the body, so a non-JSON 200 response still succeeds. */
  // HEL-952 design.md Decision 4a (round-3 CR1): the trait's `resolveHost`/`isBlocked` params
  // exist for SqlConnectorDriver's per-call seam (no constructor); this class already carries its
  // own instance-level `resolveHost`/`isBlocked` from construction (line ~55) and ignores these.
  def testConnection(
      config: RestApiConfig,
      resolveContext: ConnectorResolveContext,
      @annotation.unused overrideResolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      @annotation.unused overrideIsBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    buildResolvedRequest(config, resolveContext).flatMap {
      case Left(err)       => Future.successful(Left(err))
      case Right(request)  => issuer.issueTest(request)
    }

  /** Forwards to the existing `fetch`/`toRows` methods, routing through the shared
   *  `SchemaInferenceEngine.inferSchemaFromRows` facade (HEL-473) instead of calling `fromJson`
   *  directly on the raw response. `toRows` case-matches the same three response shapes `fromJson`
   *  handles (JSON array, single object, non-object scalar), so this produces byte-for-byte
   *  identical output to the pre-change `fromJson(json)` call (design.md Decision 1). */
  /** HEL-861 (design D6): this fetch already materializes the full row vector before schema
   *  inference runs, so `observedRowCount = Some(rows.size)` is free -- populated here, not in
   *  `SchemaInferenceEngine.inferSchemaFromRows` itself, which has no notion of a "total" (it
   *  only ever sees whatever rows it's handed). */
  def inferSchema(
      config: RestApiConfig,
      resolveContext: ConnectorResolveContext,
      @annotation.unused overrideResolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      @annotation.unused overrideIsBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
    firstPageForInference(config, resolveContext).map(_.flatMap(inferFromPage(config, _)))

  private def firstPageForInference(config: RestApiConfig, resolveContext: ConnectorResolveContext): Future[Either[String, PageResponse]] =
    fetchOverride.fold(fetchFirstPage(config, resolveContext))(fn => fn(config).map(_.map(PageResponse(_, Nil))))

  /** Page one's rows to a schema. A configured source's page one is not its size, so `observedRowCount` is withheld (HEL-1013 D8) and the paging
   *  notice is only ever raised for an unconfigured response. */
  private def inferFromPage(config: RestApiConfig, page: PageResponse): Either[String, InferredSchema] =
    toRowsEither(page.json, config.rootSelector).map { rows =>
      SchemaInferenceEngine.inferSchemaFromRows(rows).copy(
        observedRowCount = if (config.pagination.isDefined) None else Some(rows.size.toLong),
        looksPaged       = config.pagination.isEmpty && RestPagination.looksPaged(page.headers, page.json)
      )
    }

  /** HEL-1638: schema inference for a config whose Connector is NOT persisted (the propose-time dry run of an inline `url`
   *  REST root: the unpersisted Auto connector, credential `""`) or already resolved by the caller. Composes the request
   *  through the same [[RestRequestComposer.composeRequest]] the persisted path uses, issues it through [[RestRequestIssuer.issueAndParse]] (the HEL-879 SSRF
   *  choke point), then infers exactly as [[inferSchema]]. `fetchOverride`, when wired (test fixtures), replaces the fetch
   *  here as it does in [[fetch]]. */
  def inferSchemaForConnector(config: RestApiConfig, connector: Connector, credentialValue: String)(implicit
      ec: ExecutionContext
  ): Future[Either[String, InferredSchema]] = {
    val page: Future[Either[String, PageResponse]] = fetchOverride match {
      case Some(fn) => fn(config).map(_.map(PageResponse(_, Nil)))
      case None =>
        RestRequestComposer.composeRequest(config, connector, credentialValue) match {
          case Left(err)      => Future.successful(Left(err))
          case Right(request) => issuer.issuePage(request)
        }
    }
    page.map(_.flatMap(inferFromPage(config, _)))
  }

  /** HEL-1638: [[inferSchemaForConnector]] for an already-resolved, persisted Connector (decrypts its credential first). */
  def inferSchemaForResolvedConnector(config: RestApiConfig, connector: Connector)(implicit
      ec: ExecutionContext
  ): Future[Either[String, InferredSchema]] =
    credentialFor(connector).flatMap {
      case Left(err)         => Future.successful(Left(err))
      case Right(credential) => inferSchemaForConnector(config, connector, credential)
    }

  /** Forwards to the existing `fetch`/`toRowsEither` methods, truncating to `maxRows` — matching
   *  `SourceService.previewRest`'s `connector.toRows(json).take(10)` pattern. A `Left` from a
   *  broken `rootSelector` (design D5) propagates as-is so `InProcessPipelineEngine.loadRows`
   *  fails the run loudly instead of materialising zero rows.
   *
   *  HEL-861 design D2: the full row vector is already materialized here before `.take(maxRows)`,
   *  so the pre-`take` size is the true available count, free. `truncated` is strictly `all.size >
   *  maxRows` — a source of exactly `maxRows` rows is NOT truncated. */
  def fetch(
      config: RestApiConfig,
      maxRows: Int,
      resolveContext: ConnectorResolveContext,
      @annotation.unused overrideResolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      @annotation.unused overrideIsBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, FetchOutcome]] =
    config.pagination match {
      // HEL-1013 D8: `fetchOverride` has no notion of a page, so a wired override keeps today's single call.
      case Some(pagination) if fetchOverride.isEmpty => fetchPaged(config, pagination, maxRows, resolveContext)
      case _ =>
        fetch(config, resolveContext).map(_.flatMap(json => toRowsEither(json, config.rootSelector)).map { all =>
          FetchOutcome(all.take(maxRows), truncated = all.size > maxRows, availableRowCount = Some(all.size.toLong), pagingCheck = Some(PagingCheck.Clean))
        })
    }

  /** HEL-1013: follows the configured paging up to `maxRows`. A truncated outcome carries `pagesFetched` and no
   *  `availableRowCount` (the total is unknown); any failure on any page fails the whole fetch. */
  private def fetchPaged(
      config: RestApiConfig,
      pagination: RestPagination,
      maxRows: Int,
      resolveContext: ConnectorResolveContext
  )(implicit ec: ExecutionContext): Future[Either[String, FetchOutcome]] =
    resolveConnector(config.connectorId, resolveContext).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(connector) =>
        credentialFor(connector).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(credentialValue) =>
            RestRequestComposer.composeRequest(config, connector, credentialValue) match {
              case Left(err) => Future.successful(Left(err))
              case Right(request) =>
                val authShape = ConnectorAuthShape.parse(connector.config)
                new RestPagedFetch(
                  system,
                  (req, afterGuard, bodyTimeout) => issuer.issuePage(req, afterGuard, bodyTimeout),
                  json => toRowsEither(json, config.rootSelector),
                  uri => RestRequestComposer.injectAuthQueryParam(uri, authShape, credentialValue),
                  pagingTotalTimeout
                ).fetch(request, pagination, maxRows).map(_.map { paged =>
                  if (paged.truncated) FetchOutcome(paged.rows, truncated = true, availableRowCount = None, pagesFetched = Some(paged.pages), pagingCheck = Some(paged.check))
                  else FetchOutcome(paged.rows, truncated = false, availableRowCount = Some(paged.rows.size.toLong), pagingCheck = Some(paged.check))
                })
            }
        }
    }

  /** `fetchOverride` (test-only hook) is reused for the ephemeral path too — adapted through a
   *  synthetic `RestApiConfig` carrying the ephemeral request's `url`/`method`/`headers` in its
   *  `endpoint`/`method`/`headers` fields — so a single test fixture stubs both the
   *  Connector-resolving and ephemeral paths uniformly, rather than needing a second override
   *  hook. Never persisted/decoded; `connectorId` here is a fixed sentinel-shaped placeholder
   *  with no meaning beyond "this call came from the ephemeral path in a test fixture". */
  def fetchEphemeral(config: EphemeralRestConfig): Future[Either[String, JsValue]] =
    fetchOverride match {
      case Some(fn) =>
        RestApiConfig.rejectBodyOnSafeMethod(config.method, config.body) match {
          case Left(err) => Future.successful(Left(err))
          case Right(()) =>
            fn(
              RestApiConfig(
                connectorId     = "__ephemeral__",
                endpoint        = config.url,
                method          = config.method,
                headers         = config.headers,
                body            = config.body,
                bodyContentType = config.bodyContentType
              )
            )
        }
      case None =>
        RestRequestComposer.buildEphemeralRequest(config) match {
          case Left(err)      => Future.successful(Left(err))
          case Right(request) => issuer.issueAndParse(request)
        }
    }

  def testConnectionEphemeral(config: EphemeralRestConfig): Future[Either[String, Unit]] =
    RestRequestComposer.buildEphemeralRequest(config) match {
      case Left(err)      => Future.successful(Left(err))
      case Right(request) => issuer.issueTest(request)
    }

  def inferSchemaEphemeral(config: EphemeralRestConfig): Future[Either[String, InferredSchema]] =
    fetchEphemeralPage(config).map(_.flatMap(page =>
      toRowsEither(page.json, config.rootSelector)
        .map(rows => SchemaInferenceEngine.inferSchemaFromRows(rows).copy(looksPaged = RestPagination.looksPaged(page.headers, page.json)))))

  /** [[fetchEphemeral]] with the response headers (the paging notice reads a `Link` header). */
  private def fetchEphemeralPage(config: EphemeralRestConfig): Future[Either[String, PageResponse]] =
    fetchOverride match {
      case Some(_) => fetchEphemeral(config).map(_.map(PageResponse(_, Nil)))
      case None =>
        RestRequestComposer.buildEphemeralRequest(config) match {
          case Left(err)      => Future.successful(Left(err))
          case Right(request) => issuer.issuePage(request)
        }
    }
}
