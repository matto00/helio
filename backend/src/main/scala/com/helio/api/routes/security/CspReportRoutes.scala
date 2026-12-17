package com.helio.api.routes.security

import com.helio.api.http.ClientIpRateLimiter
import com.helio.services.ratelimit.{IpLimitPolicy, IpRateLimitConfig}
import com.helio.services.security.{CspReportLogger, CspReportSanitizer}
import org.apache.pekko.http.scaladsl.model.{HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.{Directives, ExceptionHandler, Route}

import scala.concurrent.duration._
import scala.util.Success
import scala.util.control.NonFatal

/** `POST /api/csp-reports` (HEL-1859 D8/D9): the public sink for browser `report-uri` violation reports. Browsers send these
 *  as a no-cors POST of `application/csp-report`, with no cookie and no preflight, and a page under `Referrer-Policy:
 *  no-referrer` sends `Origin: null`, which `cors(...)` rejects: so this is mounted OUTSIDE `cors`, CSRF, the general rate
 *  limit and authentication (see `ApiRoutesTree`), and never looks at a cookie, a token or any header.
 *
 *  Everything ignored answers `204` and logs nothing, never a status that tells the cases apart: a wrong content type, a
 *  declared or actual body over 16 KiB, a body not finished within `readTimeout`, bad JSON, a missing report. Only the
 *  sanitized values of `CspReportSanitizer` reach `CspReportLogger`; nothing here logs the body, the URI or an exception. */
final class CspReportRoutes(
    logger: CspReportLogger,
    ipLimiter: ClientIpRateLimiter = ClientIpRateLimiter.Unlimited,
    ipPolicy: IpLimitPolicy = IpRateLimitConfig.Defaults.cspReport,
    readTimeout: FiniteDuration = CspReportRoutes.ReadTimeout
) extends Directives {

  private val noContent: Route = complete(StatusCodes.NoContent)

  /** Any failure while handling is also `204`: the report is advisory, and the response is ignored by the browser. */
  private val quiet: ExceptionHandler = ExceptionHandler { case NonFatal(_) => noContent }

  val routes: Route =
    path("api" / "csp-reports") {
      post {
        // Counted before the entity is looked at (an oversized or wrong-type body still spends it); only an over-limit
        // address sees 429, with Retry-After. The same address resolution as every other per-address budget (HEL-837).
        ipLimiter.limit(ipPolicy) {
          handleExceptions(quiet) {
            extractRequestEntity { entity =>
              val tooLarge = entity.contentLengthOption.exists(_ > CspReportRoutes.MaxBodyBytes)
              if (tooLarge || entity.contentType.mediaType.value.toLowerCase != CspReportRoutes.MediaType) noContent
              else
                extractMaterializer { implicit mat =>
                  onComplete(entity.withSizeLimit(CspReportRoutes.MaxBodyBytes).toStrict(readTimeout)) {
                    case Success(strict: HttpEntity.Strict) if strict.data.length <= CspReportRoutes.MaxBodyBytes =>
                      CspReportSanitizer.sanitize(strict.data.utf8String).foreach(logger.log)
                      noContent
                    case _ => noContent
                  }
                }
            }
          }
        }
      }
    }
}

object CspReportRoutes {
  val MaxBodyBytes: Long         = 16L * 1024
  val ReadTimeout: FiniteDuration = 5.seconds
  val MediaType: String          = "application/csp-report"
}
