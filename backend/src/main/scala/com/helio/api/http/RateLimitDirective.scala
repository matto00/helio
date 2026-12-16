package com.helio.api.http

import com.helio.api.ErrorResponse
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken, `Retry-After`}
import org.apache.pekko.http.scaladsl.server.{Directive0, Directive1, RequestContext}
import org.apache.pekko.http.scaladsl.server.Directives._
import com.helio.api.protocols.ResourceProtocol
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, UserSessionRepository}
import com.helio.services.auth.ApiTokenService
import com.helio.services.ratelimit.{RateLimitResult, RateLimiter}

import scala.concurrent.ExecutionContext
import scala.util.{Failure, Success}

/** Reusable per-principal request rate-limiting directive (HEL-495 design.md D3/D4). Follows the
 *  `AuthDirectives`/`AclDirective` style: resolves its own bucket key by inspecting the request
 *  directly, independent of `AuthDirectives`'s identity directives, so it can compose ahead
 *  of/around `optionalAuthenticate` and `authenticate` alike rather than only after one of them
 *  has already run.
 *
 *  Key priority (design.md D3), matching `AuthDirectives.resolveIdentity`'s own
 *  session-over-header precedence exactly:
 *   1. `helio_session` cookie present -> resolve via [[UserSessionRepository.findValidSession]].
 *      Resolves -> `"user:<userId>"`. Does not resolve -> **do not fall through to the header**
 *      (mirrors `resolveIdentity`'s own short-circuit) -> the request has no credential (below).
 *   2. No cookie, `Authorization: Bearer helio_pat_...` present -> resolve via
 *      [[ApiTokenRepository.findPrincipalByTokenHash]]. Resolves -> `"pat:<tokenId>"` (regardless
 *      of whether the token is scoped -- scoping is orthogonal to rate-limit keying). Does not
 *      resolve -> the request has no credential.
 *   3. Neither credential present, or either did not resolve -> handed to `credentialless`
 *      (HEL-837: the per-client-address `anonymous` budget; see `ClientIpRateLimiter`).
 *
 *  A lookup that FAILS (a database error) is neither: it passes through unthrottled, so the same
 *  outage that makes the lookup fail is answered `503` by the auth directives rather than `429`
 *  (HEL-1577) -- and a valid user is never refused for an address budget. A request whose credential
 *  resolves never touches an address bucket (HEL-837 D2 T10). */
class RateLimitDirective(
    limiter: RateLimiter,
    userSessionRepo: UserSessionRepository,
    apiTokenRepo: Option[ApiTokenRepository],
    defaultLimit: Int,
    windowSeconds: Int,
    // HEL-1630: the 429 body, so a route with its own limiter can say which budget it exhausted.
    exceededMessage: String = "Rate limit exceeded",
    // HEL-837: what a request with no resolving credential goes through (the per-address `anonymous` budget).
    credentialless: Directive0 = pass
)(implicit ec: ExecutionContext)
    extends ResourceProtocol {

  private sealed trait Credential
  private final case class Resolved(key: String) extends Credential
  private case object Missing extends Credential
  private case object LookupFailed extends Credential

  /** What the request's credential is: a bucket key, nothing (absent, or present and not resolving), or a failed lookup. */
  private val resolveCredential: Directive1[Credential] =
    optionalCookie(SessionCookies.Name).flatMap {
      case Some(cookie) =>
        onComplete(userSessionRepo.findValidSession(cookie.value)).flatMap {
          case Success(Some(user)) => provide[Credential](Resolved(s"user:${user.id.value}"))
          case Success(None)       => provide[Credential](Missing)
          case Failure(_)          => provide[Credential](LookupFailed)
        }
      case None =>
        optionalHeaderValueByType(Authorization).flatMap {
          case Some(Authorization(OAuth2BearerToken(token)))
              if apiTokenRepo.isDefined && token.startsWith(ApiTokenService.TokenPrefix) =>
            val hash = ApiTokenService.sha256Hex(token)
            onComplete(apiTokenRepo.get.findPrincipalByTokenHash(hash)).flatMap {
              case Success(Some((_, tokenId, _))) => provide[Credential](Resolved(s"pat:${tokenId.value}"))
              case Success(None)                  => provide[Credential](Missing)
              case Failure(_)                     => provide[Credential](LookupFailed)
            }
          case _ => provide[Credential](Missing)
        }
    }

  /** Enforces `limit` requests per `windowSeconds` (defaulting to the configured global limit) for
   *  the resolved bucket key. On exceed, completes 429 with a `Retry-After` header and a JSON
   *  `ErrorResponse` body (design.md D5); the inner route is never invoked for a rejected request.
   *  A request with no credential goes through `credentialless`; one whose lookup failed passes.
   *
   *  HEL-1630: a request for which `exempt` holds passes without touching its user/PAT bucket -- used by the general `/api`
   *  wrap for the routes that carry their own limiter. A credential-less exempt request is still counted by `credentialless`
   *  (HEL-837). Exemption skips nothing else: CSRF and scoped-token confinement wrap this directive from outside and inside. */
  def rateLimit(limit: Int = defaultLimit, exempt: RequestContext => Boolean = _ => false): Directive0 =
    extractRequestContext.flatMap { requestContext =>
      resolveCredential.flatMap {
        case LookupFailed => pass
        case Missing      => credentialless
        case Resolved(key) =>
          if (exempt(requestContext)) pass
          else
            limiter.tryAcquire(key, limit, windowSeconds) match {
              case RateLimitResult.Allowed => pass
              case RateLimitResult.Exceeded(retryAfterSeconds) =>
                respondWithHeader(`Retry-After`(retryAfterSeconds)) &
                  complete(StatusCodes.TooManyRequests, ErrorResponse(exceededMessage))
            }
      }
    }
}
