package com.helio.domain.connectors

import com.helio.domain.model.{AuthenticatedUser, InferredSchema}
import com.helio.services.sources.ContentSourceSupport
import spray.json.JsValue

import java.net.InetAddress
import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-822: how a `ConnectorDriver[Config]` implementation that references a `Connector`
 *  (currently only `RestApiConnectorDriver`) is allowed to resolve `connectorId`.
 *  `Owned(user)` scopes the lookup to the caller's own Connectors (`findByIdOwned`) — used
 *  by every request-driven path (`SourceService`, routes). `Internal` bypasses ownership
 *  (`findByIdInternal`) — used ONLY by the pipeline-execution path
 *  (`InProcessPipelineEngine`/`PipelineRunService`) and by the owner-checked source sample request
 *  (`SourceSampleService`, HEL-1628: it reads only after `findByIdOwned`, through the same engine load as a run), mirroring
 *  `DataSourceRepository.findByIdInternal`'s existing precedent: the pipeline itself is the
 *  access boundary for a run, not per-artifact Connector ownership (design.md Decision 11).
 *  Implementations that never reference a Connector (e.g. `SqlConnectorDriver`) ignore this
 *  parameter entirely. */
sealed trait ConnectorResolveContext
object ConnectorResolveContext {
  final case class Owned(user: AuthenticatedUser) extends ConnectorResolveContext
  case object Internal                            extends ConnectorResolveContext
}

/** Describes a single required config field for a connector kind — name/label/secret-flag only,
 *  never a value. Consumed by the HEL-484 connector registry to tell a caller (frontend or agent)
 *  what a connector needs before it constructs a create request.
 *
 *  @param name   the config field's wire key, e.g. `"password"`, `"url"`
 *  @param label  human-readable label, e.g. `"Password"`, `"URL"`
 *  @param secret whether the field's value is a credential (password/token/api-key) that should
 *                never be echoed back once set — mirrors the `HasSecrets`/`SecretField` seam
 *                (HEL-460) that redacts these same fields at the response boundary
 */
final case class ConnectorFieldDescriptor(name: String, label: String, secret: Boolean)

/** Result of a capped `ConnectorDriver.fetch` call (HEL-861). `truncated` and `availableRowCount`
 *  are independent facts, not derivable from one another: a driver may be able to prove
 *  truncation occurred without knowing the true total (SQL's `maxRows + 1` probe), so
 *  `availableRowCount` is populated ONLY when the driver actually observed a total — never
 *  synthesized from a saturation heuristic like `rows.size == maxRows` (which would produce a
 *  false positive for a source with exactly `maxRows` rows).
 *
 *  @param rows              the (possibly capped) rows returned, at most `maxRows` in length
 *  @param truncated         whether more rows existed than were returned; also set when a multi-object read left matching objects out, or (at its
 *                           listing bound) may have
 *  @param availableRowCount the true total row count, when the driver could measure it for free;
 *                           `None` when truncation is known but the total is not (or cannot be
 *                           determined without an extra round trip)
 *  @param pagesFetched      HEL-1013: `Some(n)` only when a paged fetch stopped at the row cap after `n` pages
 */
final case class FetchOutcome(
    rows: Vector[JsValue],
    truncated: Boolean,
    availableRowCount: Option[Long],
    pagesFetched: Option[Int] = None,
    // HEL-1901: `Some` only for a REST read (a read with no `pagination` is `Some(Clean)`); `None` for every other driver.
    pagingCheck: Option[PagingCheck] = None,
    // HEL-583: `Some(n)` only when a multi-object read of `n` objects left matching objects out and the row cap did not cut it.
    objectsRead: Option[Int] = None,
    // HEL-587: `Some` only for a newest-mode object read: the object read. Shown to the source's owner in a preview; never carried into a run.
    newestObject: Option[NewestObject] = None
)

/** HEL-587 D7: the object a newest-mode read picked, and when its content was written. */
final case class NewestObject(key: String, writtenAt: Instant)

/** Static capability metadata for a `ConnectorDriver[Config]` implementation.
 *  Describes properties of the connector kind itself (not a specific config
 *  instance) — consumed by the HEL-484 connector registry for aggregation.
 *
 *  @param kind                stable identifier for the connector kind, e.g. `"sql"`, `"rest_api"`
 *  @param displayName         human-readable label, e.g. `"SQL Database"`
 *  @param supportsIncremental whether the connector supports incremental/streaming refresh
 *                             (HEL-428); all connectors return `false` until that ticket lands
 *  @param authKind            coarse auth model descriptor, e.g. `"basic"`, `"configurable"` —
 *                             kept as a plain `String` here; HEL-484 may widen this to a sealed
 *                             trait once the full set of connector auth needs is known
 *  @param transport           the base transport this kind reads through (HEL-2181); required, so a new
 *                             kind cannot be registered without naming its layer
 *  @param billedPerRead       whether the provider bills the account holder for each read (HEL-2288). Required, with no default, so a
 *                             new kind has to answer: nothing but a user's request may read a billed source. This is the only
 *                             declaration of it; the frontend learns it from the source payload.
 *  @param requiredFields      the connector kind's required config fields (HEL-484) — descriptors
 *                             only, never values; defaults to `Vector.empty`
 */
final case class ConnectorMetadata(
    kind: String,
    displayName: String,
    supportsIncremental: Boolean,
    authKind: String,
    transport: ConnectorTransport,
    billedPerRead: Boolean,
    requiredFields: Vector[ConnectorFieldDescriptor] = Vector.empty
)

/** Shared lifecycle contract every v1.9 connector implements, generic over the connector's own
 *  config type (`Config`) rather than a common config supertype — each implementation keeps
 *  compile-time-checked access to its own config shape while still exposing a uniform method
 *  surface once callers hold a concrete `ConnectorDriver[X]`. Registry aggregation (HEL-484) does NOT
 *  hold `ConnectorDriver[_]` existentials — it aggregates dependency-free static `ConnectorMetadata`
 *  values instead (an `object`'s member, or a class's companion-object `val`), so enumerating
 *  every kind never requires constructing an instance (`ActorSystem`, credentials, or otherwise).
 *
 *  '''Refresh semantics''': there is no distinct `refresh` method on this trait. The default
 *  refresh behavior for every connector is a full re-fetch via `fetch` — that's what
 *  `SourceService.refreshSql`/`.refreshRest` already do today. Incremental/streaming refresh is
 *  deferred to a future extension (HEL-428) rather than baked into this SPI a ticket early.
 *
 *  '''ExecutionContext'''`: `testConnection`, `inferSchema`, and `fetch` each require a
 *  caller-supplied `implicit ec: ExecutionContext`. No implementation may source an
 *  `ExecutionContext` internally (e.g. `ExecutionContext.global`) — `SqlConnectorDriver`'s blocking JDBC
 *  work depends on running on the caller-supplied EC to avoid starving the Pekko dispatcher (see
 *  CLAUDE.md's "Avoid blocking operations in actor execution paths" rule). Every sibling connector
 *  (424-428) and every polymorphic caller (HEL-473, HEL-480) must follow the same rule.
 *
 *  '''Schema inference''' (HEL-473): any implementation's `fetch` output — `Vector[JsValue]`, one
 *  `JsObject` per row — funnels directly into `SchemaInferenceEngine.inferSchemaFromRows` to produce
 *  a correct `InferredSchema`. A connector never needs its own inference logic; it only needs to
 *  shape its native rows into that `Vector[JsValue]` (see `SqlConnectorDriver.toRows`,
 *  `RestApiConnectorDriver.toRows` for the existing examples). This is why `inferSchema`'s default
 *  implementation pattern is "fetch, then hand the rows to `inferSchemaFromRows`" rather than a
 *  connector-specific JSON-shape-aware inference step.
 *
 *  '''Fetch-error envelope''' (HEL-468): any implementation gets a diagnosable create-time envelope
 *  for free via `CreateSourceEnvelope.build` — a connector never needs its own envelope-construction
 *  code. Given a `ConnectorDriver[Config]` instance and its config, the helper calls
 *  `inferSchema` and, on `Left(err)`, returns a `CreateSourceResponse` with `inferredSchema = None`
 *  and `fetchError = Some(err)` (the caller's create request still succeeds at the HTTP level — a
 *  bad URL/credential is diagnosable and retryable rather than a hard failure); on `Right(schema)`,
 *  it projects fields via `SchemaInferenceFacade.toDataFields`, upserts them onto the source's own
 *  `inferred_schema` column (HEL-904 — no companion `DataType` row anymore), and returns
 *  `inferredSchema = Some(...)` with `fetchError = None`. `err` is forwarded unmodified — the helper never
 *  re-wraps, re-prefixes, or re-derives the HEL-311 curated category message an implementation's
 *  `inferSchema` already produced.
 *
 *  '''Secret redaction''' (HEL-460): a connector whose wire payload carries secret fields (a
 *  password, a bearer token, an API key) declares a `HasSecrets[Payload]` instance in that payload
 *  type's own companion object — see `SqlSourceConfigPayload`/`RestApiConfigPayload` for the
 *  existing examples. `DataSourceResponse.fromDomain` calls `SecretRedaction.redact` on the payload
 *  before it is returned, which masks every declared field automatically; a connector never writes
 *  its own per-field redaction code at the response boundary. This is not a method on `ConnectorDriver[Config]`
 *  itself — `Config` here is the domain config, while the seam operates one level up, on the wire
 *  payload type that already carries the same fields.
 */
trait ConnectorDriver[Config] {

  /** Static capabilities of this connector kind. */
  def metadata: ConnectorMetadata

  /** Cheap reachability/auth check — does not perform a full data fetch.
   *  `resolveContext` (HEL-822) governs how an implementation that references a `Connector`
   *  resolves it; implementations with no such reference ignore it.
   *
   *  `resolveHost`/`isBlocked` (HEL-952 design.md Decision 4a) exist ONLY so a test can inject a
   *  fake resolver / admit a known test hostname past the SSRF denylist without weakening the
   *  guard for any other host — `SqlConnectorDriver` (a singleton `object` with no constructor
   *  seam) needs these threaded per-call; `RestApiConnectorDriver` already carries its own
   *  instance-level `resolveHost`/`isBlocked` from construction and ignores these. No production
   *  call site overrides either default. */
  def testConnection(
      config: Config,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, Unit]]

  /** Infers a schema from a live sample of the connector's data. See `testConnection` for
   *  `resolveContext`/`resolveHost`/`isBlocked`. */
  def inferSchema(
      config: Config,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]]

  /** Fetches up to `maxRows` normalized rows (one `JsObject` per row), plus whether the cap
   *  truncated the read and the true total when it is known for free (HEL-861: see
   *  `FetchOutcome`). See `testConnection` for `resolveContext`/`resolveHost`/`isBlocked`.
   *
   *  `syncMarker` (HEL-2181) is the seam for incremental sync (HEL-606): where to resume. No driver uses it yet;
   *  every implementation accepts and ignores it, so a read with a marker equals one without. */
  def fetch(
      config: Config,
      maxRows: Int,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      syncMarker: Option[SyncMarker] = None
  )(implicit ec: ExecutionContext): Future[Either[String, FetchOutcome]]
}
