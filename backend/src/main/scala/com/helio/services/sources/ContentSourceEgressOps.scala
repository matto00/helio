package com.helio.services.sources

import java.net.{InetAddress, URI}
import scala.concurrent.duration._
import scala.util.{Failure, Success, Try}

private[sources] trait ContentSourceEgressOps { self: ContentSourceSupport.type =>

  /** SSRF guard: validates a caller-supplied URL *before* any request is
   *  issued. Rejects non-`http`/`https` schemes, URLs with no host, hosts
   *  that fail to resolve, and hosts that resolve to any [[isBlockedAddress]]
   *  address. `resolveHost` defaults to real DNS ([[defaultResolveHost]]);
   *  tests may inject a fake resolver to validate against a local test
   *  server's hostname without going through real DNS. `isBlocked` defaults
   *  to [[isBlockedAddress]] (host-agnostic, real production denylist);
   *  tests may override it, keyed on the *original* hostname string, to
   *  admit a single known-safe local test-server hostname (e.g. `"localhost"`)
   *  without weakening the check for any other host — see [[fetchUrl]]'s doc
   *  comment for why this is keyed on the hostname rather than the address. */
  def validateUrl(
      url: String,
      resolveHost: String => Try[Array[InetAddress]] = defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => isBlockedAddress(addr)
  ): Either[String, Unit] =
    validateAndResolve(url, resolveHost, isBlocked).map(_ => ())

  /** Shared validation core for [[validateUrl]] and [[fetchUrl]] — and, as of
   *  HEL-879, `RestApiConnectorDriver`'s `issueAndParse`/`issueTest` and
   *  `ConnectorEntityService.create`/`update` (design.md Decision 1: widen
   *  the seam by publishing this core, rather than making REST call
   *  [[fetchUrl]], which cannot build a REST request's method/headers/body/
   *  auth). Resolves the host *once* and returns the validated
   *  [[InetAddress]] alongside the `Either` result, so a caller can pin the
   *  actual TCP connection to exactly the address that was checked against
   *  the denylist — see `fetchUrl`'s doc comment for why returning `Unit`
   *  (as the pre-cycle-3 `validateUrl` did, forcing callers to re-resolve for
   *  the connection) was the root cause of the DNS-rebinding TOCTOU gap. */
  def validateAndResolve(
      url: String,
      resolveHost: String => Try[Array[InetAddress]] = defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => isBlockedAddress(addr)
  ): Either[String, InetAddress] =
    checkEgress(url, resolveHost, isBlocked) match {
      case EgressCheck.Allowed(addr)      => Right(addr)
      case EgressCheck.Invalid(msg)       => Left(msg)
      case EgressCheck.Unresolvable(msg)  => Left(msg)
      case EgressCheck.Disallowed(msg)    => Left(msg)
    }

  /** HEL-879 cycle-3 fix: a fetch-time caller (`fetchUrl`/`RestApiConnectorDriver`'s issuers)
   *  and a write-time caller (`ConnectorEntityService.create`/`update`) need DIFFERENT
   *  dispositions for the same "host does not resolve right now" outcome. Fetch-time must fail
   *  closed on it (you cannot fetch an unresolvable host anyway, and treating it as `Allowed`
   *  would be nonsensical — there is no address to pin to). Write-time must NOT fail on it: a
   *  Connector naming a not-yet-provisioned internal host, or hitting a transiently flaky
   *  resolver, must still be creatable — see `specs/connectors/connector-management/spec.md`
   *  and ticket AC1, neither of which requires refusing a merely-unresolvable host, only one
   *  "resolving to loopback, link-local, or private address space" (i.e. resolves to something
   *  disallowed). `validateAndResolve`/`validateUrl` (unchanged behavior for their existing
   *  text/pdf/image/csv/REST-fetch-time callers — always fail closed) collapse EVERY non-Allowed
   *  case to the same curated `Left` as before this method existed. `ConnectorEntityService` is
   *  the one caller that inspects this ADT directly, to tell "unresolvable" (acceptable at
   *  create/update time) apart from "resolves to a disallowed address" / "bad scheme" / "bad
   *  URL" (never acceptable, at any time) — WITHOUT resorting to message-substring matching
   *  (the pattern `CsvUrlFetchError`'s introduction, cited in design.md Decision 8, exists
   *  precisely to avoid: "only message-substring matching to recover the status, which nothing
   *  authorises"). The address-class policy itself ([[isBlockedAddress]]) is neither duplicated
   *  nor weakened here — this only reclassifies which OUTCOME of that one policy each caller
   *  treats as fatal. */
  def checkEgress(
      url: String,
      resolveHost: String => Try[Array[InetAddress]] = defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => isBlockedAddress(addr)
  ): EgressCheck =
    Try(new URI(url)).toOption match {
      case None => EgressCheck.Invalid(s"Invalid URL: $url")
      case Some(uri) =>
        Option(uri.getScheme).map(_.toLowerCase) match {
          case Some("http") | Some("https") =>
            Option(uri.getHost) match {
              case None => EgressCheck.Invalid(s"URL is missing a host: $url")
              case Some(host) => checkResolvedHost(host, resolveHost, isBlocked)
            }
          case other =>
            EgressCheck.Invalid(s"Unsupported URL scheme: ${other.getOrElse("(none)")}. Only http/https are allowed.")
        }
    }

  /** Extracted verbatim from [[checkEgress]]'s resolve-and-classify block (design.md Decision 1,
   *  round-3 CR3) so [[checkEgressHost]] can share the exact same address-class policy
   *  (`isBlocked`), the multi-A-record `addresses.exists(...)` rule, and message strings, without
   *  duplicating any of it. `noun` (defaulted to `"URL host"` for [[checkEgress]]'s call site)
   *  parameterises the curated message so a bare JDBC host validated via [[checkEgressHost]]
   *  doesn't read as though it came from a URL. */
  private[sources] def checkResolvedHost(
      host: String,
      resolveHost: String => Try[Array[InetAddress]] = defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => isBlockedAddress(addr),
      noun: String = "URL host"
  ): EgressCheck =
    resolveHost(host) match {
      case Failure(e) =>
        // HEL-311: keep the curated "Could not resolve host" prefix
        // and the (caller-supplied) hostname, drop the raw DNS
        // resolver exception tail; log the cause.
        log.warn(s"Could not resolve host '$host'", e)
        EgressCheck.Unresolvable(s"Could not resolve host '$host'")
      case Success(addresses) if addresses.isEmpty =>
        EgressCheck.Unresolvable(s"Could not resolve host '$host': no addresses returned")
      case Success(addresses) if addresses.exists(a => isBlocked(host, a)) =>
        EgressCheck.Disallowed(s"$noun '$host' resolves to a disallowed address")
      case Success(addresses) => EgressCheck.Allowed(addresses.head)(addresses.toVector)
    }

  /** Host-level SSRF entry point for a caller with no URL to speak of — a bare JDBC host
   *  (design.md Decision 1). Validates the CALLER-SUPPLIED `host` string exactly as it will be
   *  interpolated into the destination (a JDBC URL, here), not a re-parsed/normalised form of it.
   *
   *  Two independent defences run before resolution, both required (design.md's CR1 correction):
   *  the charset gate above, and a round-trip identity check that the multi-arg `URI` constructor's
   *  `getHost` equals the supplied host (normalising the IPv6 bracket form) — the backstop that
   *  fails closed if the charset gate is ever loosened. Only once both pass does the SAME shared
   *  policy core ([[checkResolvedHost]]) resolve and classify it — no policy is duplicated. */
  def checkEgressHost(
      host: String,
      resolveHost: String => Try[Array[InetAddress]] = defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => isBlockedAddress(addr)
  ): EgressCheck =
    hostCharsetPattern.findFirstIn(host) match {
      case None =>
        EgressCheck.Invalid(s"Invalid host: '$host' contains a disallowed character")
      case Some(_) =>
        Try(new URI("https", null, host, -1, null, null, null)).toOption match {
          case None =>
            EgressCheck.Invalid(s"Invalid host: '$host'")
          case Some(uri) =>
            val normalizedExpected = if (host.contains(":") && !host.startsWith("[")) s"[$host]" else host
            Option(uri.getHost) match {
              case Some(resolved) if resolved == host || resolved == normalizedExpected =>
                checkResolvedHost(host, resolveHost, isBlocked, noun = "Host")
              case _ =>
                EgressCheck.Invalid(s"Invalid host: '$host' does not round-trip through URI parsing")
            }
        }
    }
}
