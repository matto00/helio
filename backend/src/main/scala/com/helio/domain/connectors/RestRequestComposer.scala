package com.helio.domain.connectors

import com.helio.domain.model.{Connector, EphemeralRestConfig, QueryParams, RestApiConfig}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken, RawHeader}

import java.nio.charset.StandardCharsets

/** Request composition for [[RestApiConnectorDriver]], moved out of the driver unchanged (HEL-1903): URL join,
 *  templating, ordered query merge, headers and auth injection. Pure functions of their arguments: no actor system,
 *  repository or logger. */
private[connectors] object RestRequestComposer {

  /** Joins `baseUrl` and `endpoint` without naive string concatenation — collapses a doubled
   *  `/` at the seam, inserts one if neither side has it (design.md Decision 3). The
   *  migration's own URL split (Decision 7) round-trips through this same join. */
  def joinUrl(baseUrl: String, endpoint: String): String = {
    if (endpoint.isEmpty) baseUrl
    else if (baseUrl.endsWith("/") && endpoint.startsWith("/")) baseUrl + endpoint.stripPrefix("/")
    else if (!baseUrl.endsWith("/") && !endpoint.startsWith("/")) baseUrl + "/" + endpoint
    else baseUrl + endpoint
  }

  /** HEL-1638: the post-`resolveConnector` part of [[buildResolvedRequest]], factored out unchanged so the propose-time dry
   *  run composes the IDENTICAL request (templating with `parameters`, `joinUrl`, ordered query merge, headers, auth) from a
   *  `Connector` value and the credential value as an argument. `resolveConnector`, the pending guard and credential decrypt
   *  stay in the persisted caller; the unpersisted NoAuth Auto connector passes `""`. */
  private[connectors] def composeRequest(
      config: RestApiConfig,
      connector: Connector,
      credentialValue: String,
      sheetsBaseUrl: String = GoogleSheetsApi.BaseUrl,
      // HEL-595: the credential this request sends, for a Connector that signs in at a token URL or an `oauth2` one: it carries the refused-sign-in mark.
      signIn: Option[ResolvedCredential] = None
  ): Either[String, HttpRequest] = {
    val authShape = ConnectorAuthShape.parse(connector.config)
    // HEL-826 design.md Decision 3 — the structural safety guards, checked FIRST,
    // before any templating/URI/entity work: a body on GET/HEAD, or an unparseable
    // bodyContentType, short-circuits before any HttpRequest is built.
    for {
      // HEL-504 D7: defence in depth: the resolver already ran this before reading the token; a caller that skipped it is held to it here.
      _            <- GoogleSheetsRequestGuard.check(connector, config, sheetsBaseUrl)
      _            <- RestApiConfig.rejectBodyOnSafeMethod(config.method, config.body)
      parsedCt     <- RestApiConfig.parseBodyContentType(config.bodyContentType)
      resolvedBits <- resolveTemplatedRequestParts(config)
    } yield {
      val (resolvedEndpoint, resolvedQueryParams, resolvedHeaders, resolvedBody) = resolvedBits
      val method = HttpMethods.getForKey(config.method.toUpperCase).getOrElse(HttpMethods.GET)

      // HEL-844 design.md D4: a single ordered `Uri.Query` built from the endpoint's own
      // existing pairs followed by the config's pairs — preserves duplicate keys AND their
      // order. The previous per-param `uri.query().toMap` fold did NOT drop the endpoint's
      // query string outright (its distinct pairs survived); it silently REORDERED them
      // (`Map`'s hash-based iteration order, not insertion order) and COLLAPSED any
      // duplicate key within them to its last value — corrected here.
      val baseUri         = Uri(joinUrl(connector.baseUrl, resolvedEndpoint))
      val combinedPairs   = baseUri.query().toVector ++ resolvedQueryParams.pairs
      val withQueryParams = baseUri.withQuery(Uri.Query(combinedPairs: _*))
      val uri             = injectAuthQueryParam(withQueryParams, authShape, credentialValue)

      // HEL-1717 D2a: connector and source headers merge case-insensitively, the source winning (HEL-822 Decision 4), so a connector
      // `X-A` and a source `x-a` never both go out. With no name collision the merge is the old `defaultHeaders ++ resolvedHeaders`.
      val sourceNames       = resolvedHeaders.keySet.map(_.toLowerCase)
      val connectorDefaults = authShape.defaultHeaders.filterNot { case (k, _) => sourceNames.contains(k.toLowerCase) }
      // HEL-1717 D3: the connector default `Content-Type` is the body's entity content type (Pekko drops a raw `Content-Type` header),
      // never a raw header. Read after the D2a merge, so a source `Content-Type` header removes it; used only when the request has a
      // body and the source set no `bodyContentType`; one that does not parse falls back to `application/json`.
      val isContentType   = (name: String) => name.equalsIgnoreCase("content-type")
      val connectorCtType = connectorDefaults.collectFirst { case (k, v) if isContentType(k) => v }
      val entityContentType: ContentType =
        if (config.bodyContentType.isDefined) parsedCt
        else connectorCtType.flatMap(v => ContentType.parse(v.trim).toOption).getOrElse(parsedCt)
      val mergedHeaders = connectorDefaults.filterNot { case (k, _) => isContentType(k) } ++ resolvedHeaders
      val authHeaders: List[HttpHeader] = buildAuthHeaders(authShape, credentialValue)
      // Cycle-2 skeptic non-blocking note (a): a source/Connector-default header
      // colliding with the auth header's own name (e.g. "Authorization", or the
      // api-key header name) must not produce a request carrying both -- the auth
      // header (built from the decrypted credential, never client-suppliable) always
      // wins; HTTP header names are case-insensitive, so the collision check is too.
      val authHeaderNames = authHeaders.map(_.name().toLowerCase).toSet
      val baseHeaders: List[HttpHeader] = mergedHeaders
        .filterNot { case (k, _) => authHeaderNames.contains(k.toLowerCase) }
        .map { case (k, v) => RawHeader(k, v) }
        .toList

      val baseRequest = HttpRequest(method = method, uri = uri, headers = authHeaders ++ baseHeaders)
      val request = resolvedBody.fold(baseRequest)(b => baseRequest.withEntity(HttpEntity(entityContentType, b.getBytes(StandardCharsets.UTF_8))))
      // HEL-504 D9: the token travels with the request (in memory only) so an upstream error text can have it removed where it is built.
      authShape.authType match {
        case "oauth2" =>
          val redacted = RestTokenRedaction.attach(request, credentialValue)
          signIn.fold(redacted)(s => RestSignIn.attach(redacted, s.refused))
        case ClientCredentialsRules.AuthType | AuthorizationCodeRules.AuthType =>
          val redacted = RestTokenRedaction.attach(request, credentialValue, signIn.flatMap(_.issued).fold(Vector.empty[String])(_.redact))
          signIn.fold(redacted)(s => RestSignIn.attach(redacted, s.refused))
        case _ => request
      }
    }
  }

  /** HEL-823: resolves `{{name}}` placeholders in `config.endpoint`/`config.queryParams`
   *  values/`config.headers` values against `config.parameters`, applying per-context
   *  escaping (design.md Decision 3). Returns `Left(curatedError)` naming the first
   *  unresolved variable, or the first header failing the CRLF guard, before any HTTP
   *  request is constructed. */
  private def resolveTemplatedRequestParts(
      config: RestApiConfig
  ): Either[String, (String, QueryParams, Map[String, String], Option[String])] =
    for {
      endpoint <- TemplateInterpolator
        .resolveEndpoint(config.endpoint, config.parameters)
        .left
        .map(name => s"Unresolved template variable: $name")
      queryParams <- resolveQueryParams(config.queryParams, config.parameters)
      headers     <- resolveHeaderMapValues(config.headers, config.parameters)
      body <- config.body match {
        case None       => Right(None)
        case Some(tmpl) =>
          TemplateInterpolator
            .resolveJsonBody(tmpl, config.parameters)
            .left
            .map(name => s"Unresolved template variable: $name")
            .map(Some(_))
      }
    } yield (endpoint, queryParams, headers, body)

  /** Query param values: substituted raw (no extra encoding) — Pekko's `Uri.Query` already
   *  percent-encodes on render (design.md Decision 3). HEL-844 design.md D5: an ordered
   *  per-PAIR traversal (not per-unique-key), so `?tag={{a}}&tag={{b}}` resolves BOTH
   *  occurrences of a repeated key rather than collapsing them first. Keys are not templated
   *  (they were not before this change either). Failure semantics unchanged: the first
   *  unresolved variable short-circuits as a `Left` before any request is built. */
  private def resolveQueryParams(qp: QueryParams, params: Map[String, String]): Either[String, QueryParams] =
    qp.pairs.foldLeft[Either[String, Vector[(String, String)]]](Right(Vector.empty)) {
      case (acc, (k, v)) =>
        for {
          resolvedSoFar <- acc
          resolvedValue <- TemplateInterpolator.resolve(v, params).left.map(name => s"Unresolved template variable: $name")
        } yield resolvedSoFar :+ (k -> resolvedValue)
    }.map(QueryParams(_))

  /** Header values: substituted raw, then the whole resolved value is CRLF-guarded
   *  (design.md Decision 3) — a value containing `\r`/`\n` after substitution fails loud and
   *  is never sent. */
  private def resolveHeaderMapValues(map: Map[String, String], params: Map[String, String]): Either[String, Map[String, String]] =
    map.foldLeft[Either[String, Map[String, String]]](Right(Map.empty)) {
      case (acc, (k, v)) =>
        for {
          resolvedSoFar <- acc
          resolvedValue <- TemplateInterpolator.resolve(v, params).left.map(name => s"Unresolved template variable: $name")
          guardedValue  <- TemplateInterpolator.guardHeaderValue(resolvedValue)
        } yield resolvedSoFar + (k -> guardedValue)
    }

  private def buildAuthHeaders(authShape: ConnectorAuthShape, credentialValue: String): List[HttpHeader] =
    authShape.authType match {
      // HEL-504: an `oauth2` credential is the owner's access token from the token source; sent exactly like a bearer one. HEL-595: so is a
      // client-credentials access token.
      case "bearer" | "oauth2" | ClientCredentialsRules.AuthType | AuthorizationCodeRules.AuthType => List(Authorization(OAuth2BearerToken(credentialValue)))
      case "api_key" if authShape.apiKeyPlacement.contains("header") =>
        List(RawHeader(authShape.apiKeyName.getOrElse(""), credentialValue))
      case _ => Nil
    }

  /** HEL-844 design.md D4a: the auth query parameter still wins a name collision — the
   *  query-side twin of the auth-header-always-wins rule above. Today's
   *  `uri.query().toMap + (name -> value)` gave that semantics as a side effect of `Map`
   *  overwrite; a naive ordered append would NOT — it would let a source configured with
   *  `?api_key=attacker` produce `api_key=attacker&api_key=<real credential>`, which many
   *  servers resolve to the FIRST occurrence (a credential-shadowing regression). So every
   *  existing pair whose name equals `apiKeyName` is dropped first, then the credential pair
   *  is appended. */
  private[connectors] def injectAuthQueryParam(uri: Uri, authShape: ConnectorAuthShape, credentialValue: String): Uri =
    authShape.authType match {
      case "api_key" if authShape.apiKeyPlacement.contains("query") =>
        val apiKeyName  = authShape.apiKeyName.getOrElse("")
        val surviving   = uri.query().toVector.filterNot { case (k, _) => k == apiKeyName }
        uri.withQuery(Uri.Query((surviving :+ (apiKeyName -> credentialValue)): _*))
      case _ => uri
    }



  // Never resolves/persists a Connector — no auth, no normalizing join (no `baseUrl` to join
  // against). Used only by `POST /api/sources/infer|test` and inline pipeline-proposal sources
  // when the request carries a bare `url` instead of a `connectorId`.

  /** HEL-823 design.md Non-Goals: deliberately does NOT call `TemplateInterpolator` — the
   *  ephemeral path has no `RestSource`/`parameters` store to resolve against. A `{{...}}`
   *  placeholder in `config.url`/`config.headers` reaching this method is left as literal
   *  text, unchanged (existing, backward-compatible behavior; task 3.2/4.9). */
  /** HEL-826 design.md Decision 3/4 — the identical structural safety guards as
   *  `buildResolvedRequest` (`rejectBodyOnSafeMethod` + `parseBodyContentType`), applied
   *  first, before any request is built. No templating call (Decision 4 — the ephemeral path
   *  has no `parameters` store). */
  private[connectors] def buildEphemeralRequest(config: EphemeralRestConfig): Either[String, HttpRequest] =
    for {
      _        <- RestApiConfig.rejectBodyOnSafeMethod(config.method, config.body)
      parsedCt <- RestApiConfig.parseBodyContentType(config.bodyContentType)
    } yield {
      val method  = HttpMethods.getForKey(config.method.toUpperCase).getOrElse(HttpMethods.GET)
      val headers: List[HttpHeader] = config.headers.map { case (k, v) => RawHeader(k, v) }.toList
      val baseRequest = HttpRequest(method = method, uri = Uri(config.url), headers = headers)
      config.body.fold(baseRequest)(b => baseRequest.withEntity(HttpEntity(parsedCt, b.getBytes(StandardCharsets.UTF_8))))
    }
}
