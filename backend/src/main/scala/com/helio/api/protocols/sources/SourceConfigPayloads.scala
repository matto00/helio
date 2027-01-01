package com.helio.api.protocols.sources

import com.helio.domain.connectors.{RestPagination, RestRateLimit}
import com.helio.domain.engine.{RequestNameLimits, SourceReadLimits}
import com.helio.domain.model._
import com.helio.services.auth.{HasSecrets, SecretField}
import spray.json._

/** The REST and SQL source config payloads (wire shapes) and their validators, moved out of `DataSourceProtocol.scala` unchanged
 *  (HEL-1012 D8) so that file does not grow. */
final case class SqlSourceConfigPayload(
    dialect: String,
    host: String,
    port: Int,
    database: String,
    user: String,
    password: String,
    query: String,
    // HEL-1012: the raw per-source row cap, validated by the write functions and read type-only on stored decode.
    rowCap: Option[JsValue] = None,
    // HEL-1864: the raw TLS mode (`"verify"` / `"insecure"`), validated by `toDomainChecked`, read type-only (unknown = verify) on stored decode.
    tlsMode: Option[JsValue] = None,
    // HEL-2279 D1: `replace` (also when absent) or `incremental`; `cursorColumn` goes with `incremental` only (`SourceConfigValidation.sql`).
    syncMode: Option[String] = None,
    cursorColumn: Option[String] = None
)

final case class RestApiAuthPayload(
    `type`: String,
    token: Option[String],
    name: Option[String],
    value: Option[String],
    in: Option[String]
)

/** HEL-822: wire shape carries BOTH halves of design.md Decision 1's dual-support —
 *  `connectorId` (the new path) OR `url` (the legacy bare-URL path), as sibling `Option`
 *  fields; exactly one must be present (`RestApiConfigPayload.toDomain` enforces this).
 *  `auth` is retained here ONLY so a request that still carries it can be detected and
 *  rejected (400) — it is never populated by `fromDomain`/never round-tripped into a
 *  response; auth material lives entirely on the referenced Connector now. */
final case class RestApiConfigPayload(
    connectorId: Option[String] = None,
    url: Option[String] = None,
    endpoint: Option[String] = None,
    method: Option[String] = None,
    queryParams: Option[QueryParams] = None,
    headers: Option[Map[String, String]] = None,
    body: Option[String] = None,
    bodyContentType: Option[String] = None,
    rootSelector: Option[String] = None,
    auth: Option[JsValue] = None,
    // HEL-823: `Option[Map[String,String]] = None`, NOT a bare `Map` with a Scala default —
    // spray-json 1.3.6 never consults case-class defaults, only `Option` tolerates a missing
    // field (design.md Decision 2a). Every pre-existing stored config blob lacks this key.
    // NOT secret storage — round-trips unredacted on every read (`hasSecrets` below declares no
    // secret fields); never put a credential here, it belongs on the Connector.
    parameters: Option[Map[String, String]] = None,
    // HEL-1013: the raw paging config, validated by `RestApiConfigPayload.toDomain` / `validatePagination`.
    pagination: Option[JsValue] = None,
    // HEL-597: the raw rate-limit config, validated by `RestApiConfigPayload.toDomain` / `validateRateLimit`.
    rateLimit: Option[JsValue] = None,
    // HEL-1012: the raw per-source row cap and 2xx body limit, validated by the write functions and read type-only on stored decode.
    rowCap: Option[JsValue] = None,
    maxResponseBytes: Option[JsValue] = None,
    // HEL-504: how the value at the root selector becomes row objects (`"header_row"`); a plain string on the wire (spray-json ignores defaults).
    rowShape: Option[String] = None
)

object SqlSourceConfigPayload {
  /** Stored decode: total and type-only. A `rowCap` of the wrong JSON type raises `DeserializationException`, which `decodeSql` turns into
   *  its degenerate config; a value out of range decodes and fails at READ time (`SourceReadLimits.rowCap`), never here. */
  def toDomain(p: SqlSourceConfigPayload): SqlSourceConfig =
    SqlSourceConfig(
      dialect  = p.dialect,
      host     = p.host,
      port     = p.port,
      database = p.database,
      user     = p.user,
      password = p.password,
      query    = p.query,
      rowCap   = p.rowCap.filter(_ != JsNull).map(v => SourceReadLimits.parseRowCap(v).fold(msg => throw DeserializationException(msg), identity)),
      // Absent or null is the default; a present value that is not a known mode (wrong type or text) fails closed to Verify.
      tlsMode  = p.tlsMode.filter(_ != JsNull).fold(SqlTlsMode.Default)(v => v match { case JsString(s) => SqlTlsMode.parse(s).getOrElse(SqlTlsMode.Verify); case _ => SqlTlsMode.Verify }),
      // HEL-2279: a stored `replace`, or a mode this version does not know, reads as absent.
      syncMode     = WebhookSyncMode.stored(p.syncMode).getOrElse(None),
      cursorColumn = p.cursorColumn
    )

  /** HEL-1864: absent or `null` is `Verify`; `"verify"` / `"insecure"` are themselves; anything else is a message naming `tlsMode`, never coerced. */
  def validatedTlsMode(raw: Option[JsValue]): Either[String, SqlTlsMode] = raw match {
    case None | Some(JsNull) => Right(SqlTlsMode.Default)
    case Some(JsString(s))   => SqlTlsMode.parse(s).toRight(TlsModeMessage)
    case Some(_)             => Left(TlsModeMessage)
  }

  val TlsModeMessage: String = "tlsMode must be \"verify\" or \"insecure\""

  /** Write path: type AND range, a `Left` naming `rowCap` and the range for anything out of bounds, and `tlsMode` when it is not a known mode. */
  def toDomainChecked(p: SqlSourceConfigPayload): Either[String, SqlSourceConfig] =
    for {
      cap  <- SourceReadLimits.validatedRowCap(p.rowCap)
      mode <- validatedTlsMode(p.tlsMode)
      sync <- WebhookSyncMode.stored(p.syncMode)
    } yield toDomain(p.copy(rowCap = None, tlsMode = None)).copy(rowCap = cap, tlsMode = mode, syncMode = sync)

  def fromDomain(c: SqlSourceConfig): SqlSourceConfigPayload =
    SqlSourceConfigPayload(
      dialect  = c.dialect,
      host     = c.host,
      port     = c.port,
      database = c.database,
      user     = c.user,
      password = c.password,
      query    = c.query,
      rowCap   = c.rowCap.map(n => JsNumber(n)),
      tlsMode  = Some(JsString(c.tlsMode.wire)),
      syncMode     = c.syncMode,
      cursorColumn = c.cursorColumn
    )

  /** Declares `password` as the one secret field on this payload — `get` returns `None` for an
   *  empty password (preserving the existing "no spurious redaction of an unset password"
   *  exemption) and `Some(value)` otherwise. */
  implicit val hasSecrets: HasSecrets[SqlSourceConfigPayload] = HasSecrets(
    Set(
      SecretField[SqlSourceConfigPayload](
        name = "password",
        get  = p => if (p.password.isEmpty) None else Some(p.password),
        set  = (p, v) => p.copy(password = v)
      )
    )
  )
}

object RestApiConfigPayload {

  /** Reserved `connectorId` values that can never arise from client input at this decode
   *  boundary (design.md Decision 1c revised, round-3 CR2/CR3 — task 2a.2a): the sentinels
   *  `DataSourceRepository.rowToDomain` synthesizes for an undecoded/malformed stored row.
   *  Rejecting them here closes the bypass structurally, not by convention. */
  val ReservedConnectorIds: Set[String] = Set("__unmigrated__", "__malformed__")

  /** Create/update path only (design.md Decision 1c revised — NOT used for `infer`/`test`,
   *  which resolve a bare `url` ephemerally instead, never through this method). Enforces:
   *  - a request carrying an `auth` field is rejected (400) — auth lives on the Connector now.
   *  - exactly one of `connectorId`/`url` must be present (the ambiguity guard, design.md
   *    Decision 1 revised).
   *  - a present `connectorId` is structurally validated (non-empty, not a reserved sentinel)
   *    before it ever reaches `findByIdOwned`.
   *
   *  A bare `url` (no `connectorId`) is intentionally NOT resolved here — this method has no
   *  repository/user access to synthesize the implicit Connector design.md Decision 1
   *  describes; callers needing that dual-support (`SourceService.createRest`,
   *  `PipelineProposalAnalyze.resolveInlineSourceSchema`) branch on `p.url` themselves before ever
   *  reaching this method's `connectorId`-only success path. */
  /** HEL-1013: a present `pagination` must parse; also called for infer/test requests, which never follow it. */
  def validatePagination(p: RestApiConfigPayload): Either[String, Option[RestPagination]] =
    p.pagination match {
      case None | Some(JsNull) => Right(None)
      case Some(json)          => RestPagination.parse(json).map(Some(_))
    }

  /** HEL-597: a present `rateLimit` must parse; also called for infer/test requests, which never retry or throttle. */
  def validateRateLimit(p: RestApiConfigPayload): Either[String, Option[RestRateLimit]] =
    p.rateLimit match {
      case None | Some(JsNull) => Right(None)
      case Some(json)          => RestRateLimit.parse(json).map(Some(_))
    }

  /** HEL-1012: the two per-source limits, type AND range; a `Left` names the field and its range. */
  def validateLimits(p: RestApiConfigPayload): Either[String, (Option[Int], Option[Long])] =
    SourceReadLimits.validatedRowCap(p.rowCap).flatMap(cap => SourceReadLimits.validatedMaxResponseBytes(p.maxResponseBytes).map(cap -> _))

  /** Type only, for stored decode: a limit of the wrong JSON type is a `Left` (the row takes the malformed path); a value out of range
   *  decodes and fails at READ time (`SourceReadLimits.rowCap` / `bodyLimit`). */
  private def parseLimits(p: RestApiConfigPayload): Either[String, (Option[Int], Option[Long])] = {
    def parsed[A](raw: Option[JsValue])(f: JsValue => Either[String, A]): Either[String, Option[A]] =
      raw.filter(_ != JsNull).fold[Either[String, Option[A]]](Right(None))(f(_).map(Some(_)))
    parsed(p.rowCap)(SourceReadLimits.parseRowCap).flatMap(cap => parsed(p.maxResponseBytes)(SourceReadLimits.parseMaxResponseBytes).map(cap -> _))
  }

  /** Every optional read-tuning config of a REST source, validated together (pagination, rate limit, then the limits). */
  def validateTuning(p: RestApiConfigPayload): Either[String, (Option[RestPagination], Option[RestRateLimit], Option[Int], Option[Long])] =
    namesProblem(p).toLeft(()).flatMap(_ => validatePagination(p)).flatMap(pagination =>
      validateRateLimit(p).flatMap(rateLimit => validateLimits(p).map { case (cap, bytes) => (pagination, rateLimit, cap, bytes) })
    )

  /** HEL-2221: the refusal when more than 8 `headers` or `parameters` names share one hash code (write paths only; a stored read never refuses). */
  def namesProblem(p: RestApiConfigPayload): Option[String] =
    // Iterators and a `Vector`, never `Set ++ Set`: `keys` is a Set and concatenating two builds a hashed set of the names, which is the quadratic cost this check prevents.
    RequestNameLimits.problem(Vector.from(p.headers.iterator.flatMap(_.keysIterator) ++ p.parameters.iterator.flatMap(_.keysIterator)))

  /** Write path: everything, limits included, type and range. */
  def toDomain(p: RestApiConfigPayload): Either[String, RestApiConfig] = build(p, validateLimits, write = true)

  /** Stored decode: exactly [[toDomain]] minus the two limit RANGE checks (they stay type-checked), so `decodeRest` loses none of its
   *  other validation (pagination, rateLimit, auth, connector id) and a stored value over a lowered ceiling still decodes. */
  def toDomainStored(p: RestApiConfigPayload): Either[String, RestApiConfig] = build(p, parseLimits, write = false)

  /** HEL-504 D4: write path, an unknown `rowShape` is a message naming it, and `rowShape` with `pagination` is refused (every page would start with a
   *  header row). Stored decode stays total: an unknown stored value reads as no row shape. */
  def validateRowShape(p: RestApiConfigPayload, write: Boolean = true): Either[String, Option[RowShape]] =
    p.rowShape match {
      case None => Right(None)
      case Some(raw) =>
        RowShape.parse(raw) match {
          case Some(_) if write && p.pagination.exists(_ != JsNull) => Left("rowShape cannot be combined with pagination: every page would start with a header row")
          case Some(shape)                                          => Right(Some(shape))
          case None if write => Left(s"rowShape must be one of: ${RowShape.All.map(s => "\"" + s.wire + "\"").mkString(", ")}")
          case None          => Right(None)
        }
    }

  private def build(
      p: RestApiConfigPayload,
      limits: RestApiConfigPayload => Either[String, (Option[Int], Option[Long])],
      write: Boolean
  ): Either[String, RestApiConfig] =
    if (write && namesProblem(p).isDefined)
      Left(RequestNameLimits.Message)
    else if (p.auth.isDefined)
      Left("auth is not accepted on a REST source — auth lives on the referenced Connector")
    else
      (p.connectorId, p.url) match {
        case (Some(_), Some(_)) => Left("provide exactly one of connectorId or url")
        case (None, None)       => Left("Missing required fields: connectorId or url")
        case (None, Some(_))    => Left("legacy-url: caller must resolve the implicit Connector")
        case (Some(cidRaw), None) =>
          val cid = cidRaw.trim
          if (cid.isEmpty || ReservedConnectorIds.contains(cid))
            Left("Connector not found")
          else
            validatePagination(p).flatMap(pagination => validateRateLimit(p).flatMap(rateLimit => validateRowShape(p, write).flatMap(rowShape => limits(p).map { case (rowCap, maxResponseBytes) =>
              RestApiConfig(
                connectorId = cid,
                endpoint    = p.endpoint.getOrElse(""),
                method      = p.method.getOrElse("GET"),
                queryParams     = p.queryParams.getOrElse(QueryParams.empty),
                headers         = p.headers.getOrElse(Map.empty),
                body            = p.body,
                bodyContentType = p.bodyContentType,
                rootSelector    = p.rootSelector,
                parameters      = p.parameters.getOrElse(Map.empty),
                pagination      = pagination,
                rateLimit       = rateLimit,
                rowCap          = rowCap,
                maxResponseBytes = maxResponseBytes,
                rowShape         = rowShape
              )
            })))
      }

  def fromDomain(c: RestApiConfig): RestApiConfigPayload =
    RestApiConfigPayload(
      connectorId     = Some(c.connectorId),
      url             = None,
      endpoint        = if (c.endpoint.isEmpty) None else Some(c.endpoint),
      method          = Some(c.method),
      queryParams     = if (c.queryParams.pairs.isEmpty) None else Some(c.queryParams),
      headers         = if (c.headers.isEmpty) None else Some(c.headers),
      body            = c.body,
      bodyContentType = c.bodyContentType,
      rootSelector    = c.rootSelector,
      auth            = None,
      parameters      = if (c.parameters.isEmpty) None else Some(c.parameters),
      pagination      = c.pagination.map(RestPagination.toJson),
      rateLimit       = c.rateLimit.map(RestRateLimit.toJson),
      rowCap          = c.rowCap.map(n => JsNumber(n)),
      maxResponseBytes = c.maxResponseBytes.map(n => JsNumber(n)),
      rowShape         = c.rowShape.map(_.wire)
    )

  /** No secret fields remain on this payload (HEL-822 task 1.5) — auth/credential material
   *  lives entirely on the referenced Connector, resolved separately via
   *  `ConnectorCredentialRepository.decryptForUse`, never echoed on a `DataSource` response.
   *  Kept (empty) rather than removed so `DataSourceResponse.fromDomain`'s
   *  `SecretRedaction.redact` call keeps compiling unchanged — a `HasSecrets[Config]` instance
   *  must exist in implicit scope for any redacted config type. */
  implicit val hasSecrets: HasSecrets[RestApiConfigPayload] = HasSecrets(Set.empty)
}

