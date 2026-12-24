package com.helio.services.sources

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.ClientTransport
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.settings.ConnectionPoolSettings
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.Sink
import com.helio.domain.model.{DataField, DataFieldType}
import org.slf4j.LoggerFactory

import java.net.{Inet6Address, InetAddress, InetSocketAddress, URI}
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Success, Try}

/** Reusable seam for content connectors (HEL-215 text/Markdown, first
 *  consumer; HEL-214 PDF and HEL-216 image extend the same helpers rather
 *  than reimplementing metadata-field construction or URL fetch-and-store
 *  plumbing). Deliberately content-agnostic — callers supply their own
 *  content `DataFieldType` (`StringBodyType` for text, `BinaryRefType` for
 *  PDF/image); the per-connector extraction/storage logic (e.g. PDF text
 *  extraction, image binary storage) stays in each connector's own service. */
object ContentSourceSupport extends ContentSourceEgressOps {

  private[sources] val log = LoggerFactory.getLogger(getClass)

  /** Build the `{content, filename, sizeBytes}` `DataField` triple every
   *  content connector upserts onto its source's `inferred_schema`. This is the single place that
   *  fixes the metadata field names/types across connector kinds, so every
   *  content connector's inferred schema shape is consistent.
   *
   *  `filename`/`sizeBytes` are accepted for call-site symmetry with the
   *  ingestion path — the returned *schema* (names + types) is fixed
   *  regardless of their values; only the content field's `DataFieldType`
   *  varies per connector. */
  def metadataFields(
      contentFieldType: DataFieldType,
      @annotation.unused filename: String,
      @annotation.unused sizeBytes: Long
  ): Vector[DataField] =
    Vector(
      DataField("content", "Content", DataFieldType.asString(contentFieldType), nullable = false),
      DataField("filename", "Filename", DataFieldType.asString(DataFieldType.StringType), nullable = false),
      DataField("sizeBytes", "Size (bytes)", DataFieldType.asString(DataFieldType.IntegerType), nullable = false)
    )

  /** Hard ceiling on fetched response size, independent of any individual
   *  connector's business-rule max (e.g. text's `TEXT_MAX_FILE_SIZE_BYTES`).
   *
   *  Root cause (probe-confirmed): `HttpEntity.toStrict(timeout)` — with no
   *  explicit byte limit — defaults to the actor system's
   *  `pekko.http.parsing.max-to-strict-bytes` setting (8 MiB), a *different*
   *  config key from `max-content-length` (which defaults to `infinite` on
   *  the client side and does not gate `toStrict` at all). Overriding
   *  `ClientConnectionSettings`/`ParserSettings.max-content-length` per
   *  request therefore has no effect on this cap — passing an explicit
   *  `maxBytes` to the `toStrict(timeout, maxBytes)` overload is the actual
   *  fix, bypassing the config-driven default entirely. This cap is
   *  deliberately generous — the per-connector service-layer check (not this
   *  cap) is what enforces the user-facing limit. */
  private val fetchSizeLimitBytes: Long = 104857600L // 100 MiB

  /** Per-kind business-rule size ceilings (HEL-881): defined exactly once here
   *  so `DataSourceService`'s manual-refresh path and `PipelineRunService`'s
   *  run-path seam read the same value rather than each keeping its own
   *  literal default that could silently diverge — the same
   *  `CSV_MAX_FILE_SIZE_BYTES`-pattern consolidation `CsvUrlFetch.maxFileSizeBytes`
   *  already applies to CSV. Unchanged in value from the pre-existing
   *  `DataSourceService` defaults. */
  val textMaxBytes: Long =
    sys.env.get("TEXT_MAX_FILE_SIZE_BYTES").flatMap(_.toLongOption).getOrElse(10485760L)
  val pdfMaxBytes: Long =
    sys.env.get("PDF_MAX_FILE_SIZE_BYTES").flatMap(_.toLongOption).getOrElse(20971520L)
  val imageMaxBytes: Long =
    sys.env.get("IMAGE_MAX_FILE_SIZE_BYTES").flatMap(_.toLongOption).getOrElse(20971520L)

  /** Default (production) host resolver — real DNS/hosts-file resolution via
   *  the JVM. `fetchUrl`'s (and `DataSourceService`'s) `resolveHost` parameter
   *  exists so tests can inject a fake resolver and exercise the SSRF guard's
   *  *validation* branch against a local-loopback test server without
   *  weakening the guard actually used in production (no production call
   *  site overrides this default — `ApiRoutes`/`DataSourceService` both fall
   *  back to this). Public so callers can build a resolver that special-cases
   *  a known test hostname and delegates everything else here. */
  def defaultResolveHost(host: String): Try[Array[InetAddress]] =
    Try(InetAddress.getAllByName(host))

  /** Special-use ranges no public source host uses and no `InetAddress` predicate covers, as (network, prefix length).
   *  An IPv4-mapped IPv6 address needs no row: the JDK hands it over as an `Inet4Address`. The networks are address
   *  literals, so building the table does no lookup.
   *
   *  Each prefix is refused whole, not only where it embeds a private IPv4 address. The known cost: a network that
   *  reaches IPv4 hosts through DNS64 answers public names with `64:ff9b::/96` addresses, so those hosts are refused
   *  there. */
  private val specialUseRanges: Seq[(Array[Byte], Int)] = Seq(
    "0.0.0.0"      -> 8,  // "this network"
    "100.64.0.0"   -> 10, // carrier-grade NAT
    "192.0.0.0"    -> 24, // IETF protocol assignments
    "198.18.0.0"   -> 15, // benchmarking
    "240.0.0.0"    -> 4,  // reserved, broadcast included
    "::"           -> 96, // IPv4-compatible
    "::ffff:0:0:0" -> 96, // IPv4-translated
    "64:ff9b::"    -> 96, // NAT64
    "64:ff9b:1::"  -> 48, // local-use NAT64
    "2001::"       -> 32, // Teredo
    "2002::"       -> 16  // 6to4
  ).map { case (network, bits) => InetAddress.getByName(network).getAddress -> bits }

  /** `true` for any address a caller-supplied URL must never be allowed to
   *  reach: loopback, link-local (including the `169.254.0.0/16` cloud
   *  metadata range), RFC1918 private (IPv4) / deprecated site-local (IPv6),
   *  unique-local IPv6 (`fc00::/7` — not covered by `isSiteLocalAddress`),
   *  any-local (`0.0.0.0`/`::`), multicast, and [[specialUseRanges]]. */
  def isBlockedAddress(addr: InetAddress): Boolean =
    addr.isLoopbackAddress ||
      addr.isLinkLocalAddress ||
      addr.isSiteLocalAddress ||
      addr.isAnyLocalAddress ||
      addr.isMulticastAddress ||
      isUniqueLocalIPv6(addr) ||
      isSpecialUse(addr)

  private def isSpecialUse(addr: InetAddress): Boolean = {
    val bytes = addr.getAddress
    specialUseRanges.exists { case (network, bits) =>
      bytes.length == network.length &&
      (0 until bits).forall(i => ((bytes(i / 8) ^ network(i / 8)) & (0x80 >> (i % 8))) == 0)
    }
  }

  /** `fc00::/7` (RFC 4193 unique local addresses) — `InetAddress.isSiteLocalAddress`
   *  only recognizes the deprecated IPv6 site-local prefix (`fec0::/10`), not
   *  this range, so it needs an explicit check of the address's top 7 bits. */
  private def isUniqueLocalIPv6(addr: InetAddress): Boolean = addr match {
    case a: Inet6Address =>
      val firstByte = a.getAddress()(0) & 0xff
      (firstByte & 0xfe) == 0xfc
    case _ => false
  }

  /** Strict charset gate (design.md Decision 1, task 1.2/1.2a) applied to a bare host BEFORE any
   *  `URI` construction is attempted — refuses any character outside `[A-Za-z0-9.\-:\[\]]`. This
   *  is the primary defence against a host string that would be reinterpreted (not rejected) by
   *  the multi-arg `URI` constructor (`evil.test/@internal`, `host,other`, etc. — see design.md's
   *  withdrawn CR1 claim for why the constructor alone cannot be relied on). Deliberately excludes
   *  `_` (round-2 non-blocking note): `my_db.internal` is refused here, matching the single-arg
   *  `URI` parse `checkEgress` already used, which also rejects underscored hostnames — this
   *  extends existing accepted behaviour rather than introducing a new break. */
  private[sources] val hostCharsetPattern = """^[A-Za-z0-9.\-:\[\]]+$""".r

  /** Builds a [[ClientTransport]] that ignores the host/port Pekko HTTP's
   *  connection pool would normally use for its *own* DNS resolution, and
   *  always connects to `pinnedAddress` instead.
   *
   *  Root cause (probe-confirmed, HEL-215 cycle-3 fix — closes the
   *  DNS-rebinding TOCTOU the cycle-2 guard left open): [[ClientTransport.TCP]]
   *  (the default transport) builds an *unresolved* `InetSocketAddress` from
   *  the request's hostname (`InetSocketAddress.createUnresolved`) — Pekko's
   *  own source comment on that default explains this is deliberate, "so
   *  that DNS resolution is performed for every new connection." That is
   *  exactly the second, independent resolution that let a rebinding-DNS
   *  attacker defeat [[resolveValidated]]'s address-range check: the address
   *  it validated was discarded, and the *real* TCP connection re-resolved
   *  the same hostname a second time, free to land anywhere. Passing an
   *  *already-resolved* `InetSocketAddress` (built from the validated
   *  [[InetAddress]], not a hostname string) here means no further DNS
   *  lookup happens for the connection at all — the socket connects to
   *  literally the same address [[resolveValidated]] already checked.
   *  `ClientTransport.withCustomResolver`'s `lookup` still receives the
   *  original `(host, port)` Pekko computed from the request's URI — this
   *  only overrides *where the TCP connection is made*; the `Host` header
   *  (and, for `https`, the TLS SNI/hostname-verification target) are set
   *  independently from the request's `Uri`/`ConnectionContext` and are
   *  untouched by this transport, so they still carry the original
   *  hostname. */
  def pinnedTransport(pinnedAddress: InetAddress): ClientTransport =
    ClientTransport.withCustomResolver { (_, port) =>
      Future.successful(new InetSocketAddress(pinnedAddress, port))
    }

  /** The pinned settings of a validated [[InetAddress]] (from [[validateAndResolve]]), for a caller that opens its own
   *  connection (`GuardedObjectFetch`). A REST or URL request is sent by [[PinnedExchange]] instead, over a
   *  [[PinnedLane]] built from the same settings. Callers must still run [[validateAndResolve]] on every request. */
  def pinnedPoolSettings(pinnedAddress: InetAddress)(implicit system: ActorSystem[_]): ConnectionPoolSettings =
    PinnedPoolSettingsCache(system.classicSystem).settingsFor(pinnedAddress)

  /** Raw-bytes HTTP GET for URL-based content ingestion, sent by [[PinnedExchange]]
   *  as a REST request is; it returns the response body as bytes (not parsed JSON)
   *  and has no auth support. HEL-214/HEL-216 reuse this instead of writing their
   *  own HTTP client code for URL ingestion.
   *
   *  SSRF guard (HEL-215 cycle-2 fix, DNS-rebinding TOCTOU closed in cycle 3):
   *  [[resolveValidated]] runs before any request is issued, rejecting
   *  disallowed schemes/hosts/addresses (see `design.md`'s "Reusable seam #2"
   *  for the full rationale) — and its resolved [[InetAddress]] is threaded
   *  into [[pinnedTransport]] so the *actual* TCP connection is forced to
   *  that exact address (via an address-keyed, reused connection — HEL-1254) rather than letting Pekko HTTP re-resolve the
   *  hostname independently when it opens the connection (the DNS-rebinding
   *  bypass a cold-skeptic final-gate review found in cycle 2 — see
   *  `pinnedTransport`'s doc comment for the full mechanism). Redirects are
   *  never auto-followed — Pekko HTTP's low-level `Http().singleRequest`
   *  does not follow 3xx responses itself, so a redirect to an internal
   *  address is simply returned as a non-success status (handled below,
   *  generic message, no body echoed) rather than silently chased. */
  def fetchUrl(
      url: String,
      resolveHost: String => Try[Array[InetAddress]] = defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => isBlockedAddress(addr),
      // One deadline for the lookup, connect, headers and body; a test shortens it.
      timeout: FiniteDuration = PinnedExchange.RequestTimeout
  )(implicit system: ActorSystem[_]): Future[Either[String, Array[Byte]]] = {
    implicit val ec: ExecutionContext = system.executionContext
    implicit val mat: Materializer    = Materializer(system)

    val started = System.nanoTime()
    PinnedExchange
      .resolve(url, resolveHost, isBlocked, timeout)
      .flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(pinnedAddress) =>
          val left = (timeout - (System.nanoTime() - started).nanos).max(1.millis)
          PinnedExchange[Either[String, Array[Byte]]](HttpRequest(uri = url), pinnedAddress, left) { response =>
            // HEL-1877: the non-2xx message carries no body, so stop reading it (cancelling the entity releases the
            // connection) instead of reading up to 100 MiB to discard it.
            // Root cause (probe-confirmed): Pekko HTTP's `StatusCode.isSuccess`
            // is `true` for *any* non-4xx/5xx status — `Redirection` (3xx)
            // extends the same `HttpSuccess` marker trait as `Success` (2xx),
            // distinguished only by `isRedirection`. Using `isSuccess` alone
            // here would treat a 3xx response's body (e.g. a redirect stub
            // page) as successfully-fetched content instead of rejecting it —
            // this is exactly the redirect-to-internal case the SSRF guard
            // must close, since Pekko's low-level client never auto-follows
            // the redirect itself. Checking the 2xx range explicitly is what
            // actually fixes this (not a cosmetic rename of `isSuccess`).
            val code = response.status.intValue()
            if (code >= 200 && code < 300)
              response.entity.toStrict(timeout, fetchSizeLimitBytes).map(entity => Right(entity.data.toArray))
            else {
              response.entity.dataBytes.runWith(Sink.cancelled)
              Future.successful(Left(s"Upstream returned HTTP $code"))
            }
          }.answer
      }
      .recover { case e =>
        // HEL-311: keep the "Request failed" category prefix, drop the
        // raw exception tail; log the cause.
        log.error("Content source URL fetch failed", e)
        Left("Request failed")
      }
  }

  /** [[fetchUrl]] plus a caller-supplied `maxBytes` business-rule size check
   *  (HEL-881 design.md Decision 3) — the one shared fetch-and-size-check path
   *  for text/pdf/image, reused by both the manual-refresh service and the
   *  pipeline-engine run-path seam so the two cannot drift on what counts as
   *  "too large". Mirrors `CsvUrlFetch.fetch`'s size check, but stays
   *  http-or-https (unlike CSV's https-only gate) and has no non-CSV-body
   *  gate — `csv-url-ingestion`'s spec requires both to stay CSV-only. */
  def fetchUrlWithLimit(
      url: String,
      maxBytes: Long,
      resolveHost: String => Try[Array[InetAddress]] = defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => isBlockedAddress(addr)
  )(implicit system: ActorSystem[_]): Future[Either[String, Array[Byte]]] = {
    implicit val ec: ExecutionContext = system.executionContext
    fetchUrl(url, resolveHost, isBlocked).map {
      case Left(err) => Left(err)
      case Right(bytes) =>
        if (bytes.length.toLong > maxBytes)
          Left(s"File at $url exceeds the maximum allowed size of $maxBytes bytes")
        else
          Right(bytes)
    }
  }

  /** Extensions accepted by the text/Markdown connector (HEL-215). */
  val TextExtensions: Set[String] = Set("txt", "md")

  /** Extensions accepted by the PDF connector (HEL-214). */
  val PdfExtensions: Set[String] = Set("pdf")

  /** Extensions accepted by the image connector (HEL-216). */
  val ImageExtensions: Set[String] = Set("png", "jpg", "jpeg", "gif", "webp", "bmp")

  /** Validate a filename's extension against `allowed` (lower-cased, no
   *  leading dot). Returns the lower-cased extension on success. Shared by
   *  both the upload path (filename from the multipart part) and the URL
   *  path (filename derived from the URL's last path segment). */
  def validateExtension(filename: String, allowed: Set[String]): Either[String, String] = {
    val ext = filename.lastIndexOf('.') match {
      case -1 => ""
      case i  => filename.substring(i + 1).toLowerCase
    }
    if (allowed.contains(ext)) Right(ext)
    else
      Left(
        s"Unsupported file extension: '.$ext'. Supported extensions: " +
          allowed.toSeq.sorted.map("." + _).mkString(", ")
      )
  }

  /** Best-effort filename extraction from a URL's last non-empty path
   *  segment (ignoring query string / fragment). Falls back to `"downloaded"`
   *  (no extension) when the URL has no path segments — the subsequent
   *  `validateExtension` call then rejects it as an unsupported/missing
   *  extension, same as any other unrecognized filename. */
  def filenameFromUrl(url: String): String = {
    val path = Try(new URI(url).getPath).toOption.flatMap(Option(_)).getOrElse("")
    path.split("/").filter(_.nonEmpty).lastOption.getOrElse("downloaded")
  }
}
