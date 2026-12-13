package com.helio.api.routes.testhooks

import com.helio.api.ErrorResponse
import com.helio.api.JsonProtocols
import com.helio.domain.model.AuthenticatedUser
import com.helio.services.ratelimit.RateLimiter
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives
import org.apache.pekko.http.scaladsl.server.PathMatcher.Matched
import org.apache.pekko.http.scaladsl.server.{PathMatcher0, RequestContext, Route}

object TestHookRoutes {
  import Directives._

  val PathShape: PathMatcher0 = "test-hooks" / "rate-limit" / "reset"

  val PatRefusedMessage: String = "The test hook takes a session"

  private val WholePath: PathMatcher0 = Slash ~ PathShape ~ PathEnd

  /** True for exactly `POST /api/test-hooks/rate-limit/reset`; the general `/api` limiter exempts it (only when the hooks
   *  are enabled), so a caller whose bucket is exhausted can still reset it. Another method, a trailing slash or an extra
   *  segment is not exempt. */
  def isResetRequest(ctx: RequestContext): Boolean =
    ctx.request.method == HttpMethods.POST &&
      WholePath(ctx.unmatchedPath).isInstanceOf[Matched[_]]
}

/** `POST /api/test-hooks/rate-limit/reset` (HEL-2093): clears the CALLING session user's bucket (`user:<id>`, the key
 *  `RateLimitDirective.resolveKey` derives) in the general `/api` limiter, so an e2e spec can start the next batch in an
 *  empty window instead of sleeping through the 60 s one. Mounted only when `TestHooksConfig.enabled`, inside
 *  `authenticate` (no credential: refused, nothing reset). A Personal Access Token is refused with `403` before anything
 *  is touched: the general limiter keys a PAT as `pat:<tokenId>`, not the key this route clears, and a PAT must not be
 *  able to reset a session user's budget. No other limiter and no other user's key is reachable from here. */
final class TestHookRoutes(
    generalLimiter: RateLimiter,
    user: AuthenticatedUser
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  val routes: Route =
    path(TestHookRoutes.PathShape) {
      post {
        if (user.tokenId.isDefined) complete(StatusCodes.Forbidden, ErrorResponse(TestHookRoutes.PatRefusedMessage))
        else {
          generalLimiter.reset(s"user:${user.id.value}")
          complete(StatusCodes.NoContent)
        }
      }
    }
}
