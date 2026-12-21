package com.helio.domain.connectors

import com.helio.domain.engine.{SchemaInferenceEngine, SourceReadLimits}
import com.helio.domain.model.{Connector, EphemeralRestConfig, InferredSchema, RestApiConfig, RowShape, UserId}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.stream.Materializer
import spray.json._

import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import java.net.InetAddress
import scala.util.Try
import scala.util.control.NonFatal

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
    transport = ConnectorTransport.Http,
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
    pagingTotalTimeout: FiniteDuration = RestPagination.TotalTimeout,
    // HEL-597: the retry/throttle clock, sleep and jitter; tests inject a fake one, production uses the real clock.
    retryTiming: Option[RestRetryTiming] = None,
    // HEL-1012 D5: the per-instance large-read permit pool; a test injects one with a short wait or a recording wrapper.
    largeReadGate: LargeReadGate = LargeReadGate.shared,
    // HEL-1961: the per-instance slots and body/parse pools of default-limit reads; a test injects its own.
    defaultReadPools: DefaultReadPools = DefaultReadPools.shared,
    // HEL-1025: a test may shorten the connection-test deadline; production keeps `ConnectionTestFailure.TestDeadline`.
    connectionTestDeadline: FiniteDuration = ConnectionTestFailure.TestDeadline,
    // HEL-504 D5: where an `oauth2` Connector gets its bearer token; `None` fails such a read with a curated message.
    tokenSource: Option[ConnectorTokenSource] = None,
    // HEL-504 D7: the one base URL a Sheets Connector may point at; a spec points it at a local stub.
    sheetsBaseUrl: String = GoogleSheetsApi.BaseUrl
)(implicit system: ActorSystem[_])
    extends ConnectorDriver[RestApiConfig] {

  override val metadata: ConnectorMetadata = RestApiConnectorDriver.metadata

  private implicit val ec: ExecutionContext = system.executionContext
  private implicit val mat: Materializer    = Materializer(system)

  private val issuer = new RestRequestIssuer(resolveHost, isBlocked)
  private val timing = retryTiming.getOrElse(RestRetryTiming.live(system))

  /** HEL-597 D3: the engine read's issuer, retrying a rate-limited response and pacing requests per `config.rateLimit`. */
  private def retrier(config: RestApiConfig, limit: Long, reads: ReadReservations): RestRetrier =
    new RestRetrier(issuer.issueOutcome(limit, reads), timing, config.rateLimit)

  /** HEL-1012 D5/D6: runs one whole read of `config` under its effective 2xx body limit and, for an opt-in limit, under one large-read
   *  permit that is held until the bounded result the read returns exists. A stored limit out of range fails the read. */
  private def limited[A](config: RestApiConfig)(read: (Long, ReadReservations) => Future[Either[String, A]]): Future[Either[String, A]] =
    limitOf(config).fold(err => Future.successful(Left(err)), limit => largeReadGate.withPermit(limit, issuer.defaultLimit)(withReads(limit)(read(limit, _))))

  /** HEL-1961 D4b: a default-limit read gets one [[ReadReservations]] for its whole outermost scope, closed when the read's future completes;
   *  an opt-in read reserves nothing here (it holds the large-read permit instead). */
  private def withReads[A](limit: Long)(read: ReadReservations => Future[Either[String, A]]): Future[Either[String, A]] = {
    val reads = if (limit > issuer.defaultLimit) ReadReservations.Off else ReadReservations(defaultReadPools)
    (try read(reads) catch { case NonFatal(e) => Future.failed(e) }).transform { r => reads.finish(); r }
  }

  private def limitOf(config: RestApiConfig): Either[String, Long] = SourceReadLimits.bodyLimit(config, issuer.defaultLimit)

  private val resolver = new RestConnectorResolver(connectorRepoOpt, credentialRepoOpt, tokenSource, sheetsBaseUrl)
  private def resolveConnector(connectorId: String, resolveContext: ConnectorResolveContext): Future[Either[String, Connector]] =
    resolver.resolveConnector(connectorId, resolveContext)
  private def credentialFor(connector: Connector, config: RestApiConfig): Future[Either[String, String]] = resolver.credentialFor(connector, config)

  /** Joins `baseUrl` and `endpoint` without naive string concatenation (see [[RestRequestComposer.joinUrl]]); public here
   *  because `RestSourceConnectorMigration` round-trips its URL split through this same join. */
  def joinUrl(baseUrl: String, endpoint: String): String = RestRequestComposer.joinUrl(baseUrl, endpoint)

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
  private def buildResolvedRequest(config: RestApiConfig, resolveContext: ConnectorResolveContext, reads: ReadReservations): Future[Either[String, HttpRequest]] =
    resolveConnector(config.connectorId, resolveContext).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(connector) =>
        reads.principal = connector.ownerId.value // HEL-1961 D4a: the tenant who configured the upstream owns the slots
        credentialFor(connector, config).map {
          case Left(err)              => Left(err)
          case Right(credentialValue) => RestRequestComposer.composeRequest(config, connector, credentialValue, sheetsBaseUrl)
        }
    }


  /** The raw body of ONE request, whether or not `config.pagination` is set (only the run path pages, see
   *  the run-path `fetch` overload taking `maxRows`). */
  def fetch(config: RestApiConfig, resolveContext: ConnectorResolveContext): Future[Either[String, JsValue]] =
    fetchOverride.fold(withReads(issuer.defaultLimit)(reads => fetchFirstPage(config, resolveContext, issuer.defaultLimit, reads).map(_.map(_.json))))(fn => fn(config))

  /** HEL-1012 D5: [[fetch]] plus the caller's own extraction of what it keeps (a head of rows), both inside the one large-read permit, so the
   *  full body and parsed document are released only once the bounded result exists. `SourceService.previewRest` reads through this. */
  def fetchExtract[A](config: RestApiConfig, resolveContext: ConnectorResolveContext)(extract: JsValue => Either[String, A]): Future[Either[String, A]] =
    limited(config) { (limit, reads) =>
      fetchOverride.fold(fetchFirstPage(config, resolveContext, limit, reads).map(_.map(_.json)))(fn => fn(config)).map(_.flatMap(extract))
    }

  /** HEL-1013 D8: the first (only) request of a source, body and headers, for every non-paging caller. */
  private def fetchFirstPage(config: RestApiConfig, resolveContext: ConnectorResolveContext, limit: Long, reads: ReadReservations): Future[Either[String, PageResponse]] =
    buildResolvedRequest(config, resolveContext, reads).flatMap {
      case Left(err)      => Future.successful(Left(err))
      case Right(request) => issuer.issuePage(request, limit = limit, reads = reads)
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
  def toRowsEither(json: JsValue, rootSelector: Option[String] = None, rowShape: Option[RowShape] = None): Either[String, Vector[JsValue]] =
    RestRootSelector.rows(json, rootSelector, rowShape)

  /** The rows of `config`'s own reads (inference, preview): a header_row source is built only to its row cap. */
  def rowsForConfig(json: JsValue, config: RestApiConfig): Either[String, Vector[JsValue]] = RestRootSelector.read(json, config).map(_.rows)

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
    limitOf(config).fold(err => Future.successful(Left(err)), limit =>
      buildResolvedRequest(config, resolveContext, ReadReservations.Off).flatMap {
        case Left(err)       => Future.successful(Left(err))
        case Right(request)  => issuer.issueTest(request, limit, Some(config.connectorId), connectionTestDeadline)
      })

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
    limited(config)((limit, reads) => firstPageForInference(config, resolveContext, limit, reads).map(_.flatMap(inferFromPage(config, _))))

  private def firstPageForInference(config: RestApiConfig, resolveContext: ConnectorResolveContext, limit: Long, reads: ReadReservations): Future[Either[String, PageResponse]] =
    fetchOverride.fold(fetchFirstPage(config, resolveContext, limit, reads))(fn => fn(config).map(_.map(PageResponse(_, Nil))))

  /** Page one's rows to a schema. A configured source's page one is not its size, so `observedRowCount` is withheld (HEL-1013 D8) and the paging
   *  notice is only ever raised for an unconfigured response. */
  private def inferFromPage(config: RestApiConfig, page: PageResponse): Either[String, InferredSchema] =
    RestRootSelector.read(page.json, config).flatMap { read =>
      SchemaInferenceEngine.inferSchemaFromRows(read.rows).map(_.copy(
        observedRowCount = if (config.pagination.isDefined) None else Some(read.available),
        looksPaged       = config.pagination.isEmpty && RestPagination.looksPaged(page.headers, page.json)
      ))
    }

  /** HEL-1638: schema inference for a config whose Connector is NOT persisted (the propose-time dry run of an inline `url`
   *  REST root: the unpersisted Auto connector, credential `""`) or already resolved by the caller. Composes the request
   *  through the same [[RestRequestComposer.composeRequest]] the persisted path uses, issues it through [[RestRequestIssuer.issueAndParse]] (the HEL-879 SSRF
   *  choke point), then infers exactly as [[inferSchema]]. `fetchOverride`, when wired (test fixtures), replaces the fetch
   *  here as it does in [[fetch]]. */
  def inferSchemaForConnector(config: RestApiConfig, connector: Connector, credentialValue: String)(implicit
      ec: ExecutionContext
  ): Future[Either[String, InferredSchema]] = limited(config) { (limit, reads) =>
    reads.principal = connector.ownerId.value
    val page: Future[Either[String, PageResponse]] = fetchOverride match {
      case Some(fn) => fn(config).map(_.map(PageResponse(_, Nil)))
      case None =>
        RestRequestComposer.composeRequest(config, connector, credentialValue, sheetsBaseUrl) match {
          case Left(err)      => Future.successful(Left(err))
          case Right(request) => issuer.issuePage(request, limit = limit, reads = reads)
        }
    }
    page.map(_.flatMap(inferFromPage(config, _)))
  }

  /** HEL-1638: [[inferSchemaForConnector]] for an already-resolved, persisted Connector (decrypts its credential first). */
  def inferSchemaForResolvedConnector(config: RestApiConfig, connector: Connector)(implicit
      ec: ExecutionContext
  ): Future[Either[String, InferredSchema]] =
    credentialFor(connector, config).flatMap {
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
      @annotation.unused overrideIsBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      syncMarker: Option[SyncMarker] = None
  )(implicit ec: ExecutionContext): Future[Either[String, FetchOutcome]] =
    fetchInUnit(config, maxRows, resolveContext, null, syncMarker)

  /** [[fetch]] inside the caller's rows unit (a run's group, a secondary's, or `null` for a standalone unit on the shared rows pool).
   *  `syncMarker` is HEL-606's seam and is ignored here: the request is the same with or without one. */
  def fetchInUnit(
      config: RestApiConfig,
      maxRows: Int,
      resolveContext: ConnectorResolveContext,
      rows: RowsHold,
      @annotation.unused syncMarker: Option[SyncMarker] = None
  )(implicit ec: ExecutionContext): Future[Either[String, FetchOutcome]] =
    // HEL-1987 D2/C1: the rows claim is taken before the read's first slot/body acquisition (rows pool first, then slot, body, parse).
    RowsUnit.run(rows, SourceReadLimits.restClaimBytes(maxRows)) { account => // D4a: inside a run's group it starts once the free share covers its whole claim (or it is the only root running)
      limited(config) { (limit, reads) =>
        config.pagination match {
          // HEL-1013 D8: `fetchOverride` has no notion of a page, so a wired override keeps today's single call.
          case Some(pagination) if fetchOverride.isEmpty => fetchPaged(config, pagination, maxRows, resolveContext, limit, reads, account)
          case _ =>
            // The page's kept rows are charged before its parse reservation is released (the read's scope ends after this map).
            fetchWithRetry(config, resolveContext, limit, reads).map(_.flatMap(json => RestRootSelector.bounded(json, config.rootSelector, config.rowShape, maxRows)).flatMap { read =>
              val kept = read.rows.take(maxRows)
              if (account != null && !account.charge(RestRowEstimate.bytes(kept))) Left(SourceReadLimits.SourceRowsBusyMessage)
              else Right(FetchOutcome(kept, truncated = read.available > maxRows, availableRowCount = Some(read.available), pagingCheck = Some(PagingCheck.Clean)))
            })
        }
      }
    }

  /** The unpaged ENGINE read (HEL-597 D2): [[fetch]]'s request, retried and throttled; `fetchOverride` replaces it as there. */
  private def fetchWithRetry(config: RestApiConfig, resolveContext: ConnectorResolveContext, limit: Long, reads: ReadReservations): Future[Either[String, JsValue]] =
    fetchOverride.fold(
      buildResolvedRequest(config, resolveContext, reads).flatMap {
        case Left(err)      => Future.successful(Left(err))
        case Right(request) => retrier(config, limit, reads).issue(request, _ => Right(()), () => Some(30.seconds), () => None).map(_.map(_.json))
      }
    )(fn => fn(config))

  /** HEL-1013: follows the configured paging up to `maxRows`. A truncated outcome carries `pagesFetched` and no
   *  `availableRowCount` (the total is unknown); any failure on any page fails the whole fetch. */
  private def fetchPaged(
      config: RestApiConfig,
      pagination: RestPagination,
      maxRows: Int,
      resolveContext: ConnectorResolveContext,
      limit: Long,
      reads: ReadReservations,
      account: RowsAccount
  )(implicit ec: ExecutionContext): Future[Either[String, FetchOutcome]] =
    resolveConnector(config.connectorId, resolveContext).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(connector) =>
        reads.principal = connector.ownerId.value
        credentialFor(connector, config).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(credentialValue) =>
            RestRequestComposer.composeRequest(config, connector, credentialValue, sheetsBaseUrl) match {
              case Left(err) => Future.successful(Left(err))
              case Right(request) =>
                val authShape = ConnectorAuthShape.parse(connector.config)
                new RestPagedFetch(
                  system,
                  retrier(config, limit, reads).issue,
                  json => toRowsEither(json, config.rootSelector, config.rowShape),
                  uri => RestRequestComposer.injectAuthQueryParam(uri, authShape, credentialValue),
                  pagingTotalTimeout,
                  nowMillis = timing.nowMillis,
                  reads = reads,
                  account = account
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
  def fetchEphemeral(config: EphemeralRestConfig, caller: Option[UserId] = None): Future[Either[String, JsValue]] =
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
          case Right(request) =>
            withReads(issuer.defaultLimit) { reads => caller.foreach(u => reads.principal = u.value); issuer.issueAndParse(request, reads = reads) }
        }
    }

  def testConnectionEphemeral(config: EphemeralRestConfig): Future[Either[String, Unit]] =
    RestRequestComposer.buildEphemeralRequest(config) match {
      case Left(err)      => Future.successful(Left(err))
      case Right(request) => issuer.issueTest(request, config.maxResponseBytes.getOrElse(issuer.defaultLimit), deadline = connectionTestDeadline)
    }

  /** `caller` is the principal whose slots a default-limit read takes (HEL-1961 D4a): the user who asked for the bare-URL infer. */
  def inferSchemaEphemeral(config: EphemeralRestConfig, caller: Option[UserId] = None): Future[Either[String, InferredSchema]] = {
    val limit = config.maxResponseBytes.getOrElse(issuer.defaultLimit)
    largeReadGate.withPermit(limit, issuer.defaultLimit)(withReads(limit) { reads =>
      caller.foreach(u => reads.principal = u.value)
      fetchEphemeralPage(config, limit, reads).map(_.flatMap(page =>
        toRowsEither(page.json, config.rootSelector)
          .flatMap(SchemaInferenceEngine.inferSchemaFromRows)
          .map(_.copy(looksPaged = RestPagination.looksPaged(page.headers, page.json)))))
    })
  }

  /** [[fetchEphemeral]] with the response headers (the paging notice reads a `Link` header). */
  private def fetchEphemeralPage(config: EphemeralRestConfig, limit: Long, reads: ReadReservations): Future[Either[String, PageResponse]] =
    fetchOverride match {
      case Some(_) => fetchEphemeral(config, None).map(_.map(PageResponse(_, Nil)))
      case None =>
        RestRequestComposer.buildEphemeralRequest(config) match {
          case Left(err)      => Future.successful(Left(err))
          case Right(request) => issuer.issuePage(request, limit = limit, reads = reads)
        }
    }
}
