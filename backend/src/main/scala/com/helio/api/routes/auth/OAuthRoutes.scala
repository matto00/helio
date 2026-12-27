package com.helio.api.routes.auth

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{`Cache-Control`, CacheDirectives, RawHeader}
import org.apache.pekko.http.scaladsl.server.Directives
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.unmarshalling.Unmarshal
import com.helio.api._
import com.helio.infrastructure.http.OutboundClientSettings
import com.helio.api.http._
import com.helio.api.protocols.auth.{AuthErrorResponse, GoogleOAuthStartResponse}
import com.helio.api.routes.ServiceResponse
import com.helio.services.auth.{AuthService, IssuedOAuthState, LoginOutcome}
import com.helio.services.ratelimit.IpRateLimitConfig
import org.slf4j.LoggerFactory
import spray.json._

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import scala.concurrent.{ExecutionContextExecutor, Future}
import scala.util.{Failure, Success}
import scala.collection.immutable

/** Google OAuth handlers.
 *
 *  HTTP-heavy concerns (redirect kickoff, code → token exchange, userinfo
 *  fetch, CSRF state parameter) stay here because the test suite overrides
 *  `exchangeCodeForTokenImpl` / `fetchGoogleProfileImpl` as protected hooks.
 *  Once the Google profile has been obtained, the route hands off to
 *  [[AuthService.completeOAuth]] for the user upsert + session mint.
 *
 *  CSRF state generation/validation is also delegated to `AuthService` so the
 *  in-memory token store lives next to the rest of the auth surface.
 *
 *  HEL-287 CodeQL #8: the callback response no longer echoes the session
 *  token in the JSON body — it is set via `Set-Cookie` (see
 *  [[SessionCookies]]), matching `AuthRoutes` register/login. */
class OAuthRoutes(
    authService: AuthService,
    googleClientId: String = "",
    googleClientSecret: String = "",
    googleRedirectUri: String = "",
    // HEL-287: default preserves existing test call sites that construct
    // OAuthRoutes positionally without a cookie config.
    cookieConfig: CookieConfig = CookieConfig(secure = false),
    // HEL-837: per-address limits. The defaults (no limiting) serve fixtures; `ApiRoutesServiceWiring` passes both, pinned by ClientIpApiTreeSpec.
    ipLimiter: ClientIpRateLimiter = ClientIpRateLimiter.Unlimited,
    ipPolicies: IpRateLimitConfig = IpRateLimitConfig.Defaults
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private val log = LoggerFactory.getLogger(getClass)

  private implicit val ec: ExecutionContextExecutor = system.executionContext

  /** Google's token endpoint; a hook only so a spec can point the real exchange at a local server. */
  protected def tokenEndpoint: String = "https://oauth2.googleapis.com/token"

  /** `codeVerifier` is the PKCE verifier stored with the consumed state (HEL-1857); Google checks it against the
   *  `code_challenge` it saw at kickoff. No default, so a stale override fails to compile instead of dropping it. */
  protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] = {
    val formData = FormData(
      "code"          -> code,
      "client_id"     -> googleClientId,
      "client_secret" -> googleClientSecret,
      "redirect_uri"  -> googleRedirectUri,
      "grant_type"    -> "authorization_code",
      "code_verifier" -> codeVerifier
    )
    val request = HttpRequest(
      method = HttpMethods.POST,
      uri    = tokenEndpoint,
      entity = formData.toEntity
    )
    Http()(system.classicSystem).singleRequest(request, settings = OutboundClientSettings.pool(system.classicSystem)).flatMap { response =>
      Unmarshal(response.entity).to[String].flatMap { body =>
        if (response.status.isSuccess()) {
          val json        = body.parseJson.asJsObject
          val accessToken = json.fields.get("access_token").collect { case JsString(t) => t }
          accessToken match {
            case Some(token) => Future.successful(token)
            case None        => Future.failed(new RuntimeException("No access_token in Google response"))
          }
        } else {
          Future.failed(new RuntimeException(s"Google token exchange failed: ${response.status}"))
        }
      }
    }
  }

  protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] = {
    val request = HttpRequest(
      method  = HttpMethods.GET,
      uri     = "https://www.googleapis.com/oauth2/v3/userinfo",
      headers = immutable.Seq(
        RawHeader("Authorization", s"Bearer $accessToken")
      )
    )
    Http()(system.classicSystem).singleRequest(request, settings = OutboundClientSettings.pool(system.classicSystem)).flatMap { response =>
      Unmarshal(response.entity).to[String].flatMap { body =>
        if (response.status.isSuccess()) {
          Future.successful(body.parseJson.convertTo[GoogleProfile])
        } else {
          Future.failed(new RuntimeException(s"Google userinfo fetch failed: ${response.status}"))
        }
      }
    }
  }

  val routes: Route =
    concat(
      // HEL-1857: the SPA starts the flow with a credentialed request, so the binding cookie is created in the SPA's
      // own context (design.md D0). The route sits inside the tree's `requireCsrfHeader`, which asks for the CSRF
      // header only when a `helio_session` cookie is present.
      // HEL-837: both start routes spend the one `google_start` per-address budget, before any state is issued.
      path("google" / "start") {
        post {
          ipLimiter.limit(ipPolicies.googleStart) {
            startFlow { issued =>
              complete(StatusCodes.OK, GoogleOAuthStartResponse(buildGoogleAuthUrl(issued)))
            }
          }
        }
      },
      // Legacy top-level kickoff, kept for SPA bundles cached before HEL-1857: same issuance, same binding cookie.
      path("google") {
        get {
          ipLimiter.limit(ipPolicies.googleStart) {
            startFlow { issued =>
              redirect(buildGoogleAuthUrl(issued), StatusCodes.Found)
            }
          }
        }
      },
      path("google" / "callback") {
        get {
          // HEL-1857 D5: every response this route completes itself clears the binding cookie. An exception that
          // escapes the route is answered by `TopLevelErrorHandlers` outside it (no clear; the cookie expires with
          // the state). Deliberately no local `handleExceptions`: it would keep that path from the top-level handler
          // that the HEL-1861 redaction guard depends on.
          setCookie(OAuthBindingCookie.clear(cookieConfig)) {
            parameters("code".?, "error".?, "state".?) { (codeOpt, errorOpt, stateOpt) =>
              optionalCookie(OAuthBindingCookie.Name) { bindingOpt =>
                handleCallback(codeOpt, errorOpt, stateOpt, bindingOpt.map(_.value))
              }
            }
          }
        }
      }
    )

  /** Issues a state (HEL-1019: a database call, `onSuccess` rather than a blocking `Await`) and sets the binding cookie
   *  and `no-store` on whatever `respond` answers, so no intermediary caches a `Set-Cookie`-bearing response. */
  private def startFlow(respond: IssuedOAuthState => Route): Route =
    onSuccess(authService.generateCsrfState()) { issued =>
      respondWithHeader(`Cache-Control`(CacheDirectives.`no-store`)) {
        setCookie(OAuthBindingCookie.issue(issued.bindingNonce, cookieConfig)) {
          respond(issued)
        }
      }
    }

  private def handleCallback(
      codeOpt: Option[String],
      errorOpt: Option[String],
      stateOpt: Option[String],
      bindingOpt: Option[String]
  ): Route = {
    // The state check MUST still happen, and be rejected with the same 400, before any authorization-code exchange
    // with Google is attempted. HEL-1857: a missing state or binding cookie is refused without a database call; a
    // wrong binding deletes nothing. The result is the PKCE verifier stored with the state.
    val verifierF: Future[Option[String]] = (stateOpt, bindingOpt) match {
      case (Some(state), Some(binding)) => authService.validateCsrfState(state, binding)
      case _                            => Future.successful(None)
    }
    onSuccess(verifierF) {
      case None =>
        complete(StatusCodes.BadRequest, ErrorResponse("Invalid or missing OAuth state parameter"))
      case Some(verifier) =>
        errorOpt match {
          case Some("access_denied") => complete(StatusCodes.BadRequest, ErrorResponse("OAuth access denied"))
          case Some(err)             => complete(StatusCodes.BadRequest, ErrorResponse(s"OAuth error: $err"))
          case None => codeOpt match {
            case None       => complete(StatusCodes.BadRequest, ErrorResponse("OAuth error: missing authorization code"))
            case Some(code) => completeOAuthExchange(code, verifier)
          }
        }
    }
  }

  private def completeOAuthExchange(code: String, codeVerifier: String): Route = {
    val result = for {
      accessToken <- exchangeCodeForTokenImpl(code, codeVerifier)
      profile     <- fetchGoogleProfileImpl(accessToken)
      outcome     <- authService.completeOAuth(profile)
    } yield outcome

    onComplete(result) {
      // HEL-702 design.md D3: same MFA-gate branch as AuthRoutes' login —
      // SessionEstablished behaves exactly as before; MfaRequired sets no
      // cookie and echoes no user object.
      case Success(Right(LoginOutcome.SessionEstablished(authResult))) =>
        setCookie(SessionCookies.issue(authResult.token, cookieConfig)) {
          complete(StatusCodes.OK, authResult.response)
        }
      case Success(Right(LoginOutcome.MfaRequired(challengeToken))) =>
        complete(StatusCodes.OK, MfaRequiredResponse(mfaRequired = true, challengeToken = challengeToken))
      // HEL-1856: a refused Google sign-in (unverified email, or an email another account holds) is a coded 403/409 with no cookie.
      case Success(Left(refusal)) =>
        complete(ServiceResponse.authRefusalStatus(refusal), AuthErrorResponse(refusal.message, refusal.code))
      case Failure(ex) if isUpstreamOAuthError(ex) => complete(StatusCodes.BadGateway, ErrorResponse("Failed to exchange authorization code"))
      case Failure(ex) =>
        // HEL-311: never echo raw exception text to the client — log the full
        // exception + stack trace server-side and return a generic body.
        log.error("OAuth callback failed unexpectedly during code exchange", ex)
        complete(StatusCodes.InternalServerError, ErrorResponse("Internal server error"))
    }
  }

  private def buildGoogleAuthUrl(issued: IssuedOAuthState): String = {
    val params = Map(
      "client_id"             -> googleClientId,
      "redirect_uri"          -> googleRedirectUri,
      "response_type"         -> "code",
      "scope"                 -> "openid email profile",
      "state"                 -> issued.state,
      "code_challenge"        -> issued.codeChallenge,
      "code_challenge_method" -> "S256"
    )
    val queryString = params.map { case (k, v) =>
      s"${URLEncoder.encode(k, StandardCharsets.UTF_8)}=${URLEncoder.encode(v, StandardCharsets.UTF_8)}"
    }.mkString("&")
    s"https://accounts.google.com/o/oauth2/v2/auth?$queryString"
  }

  private def isUpstreamOAuthError(ex: Throwable): Boolean = {
    val msg = Option(ex.getMessage).getOrElse("")
    msg.contains("Google token exchange failed") ||
      msg.contains("Google userinfo fetch failed") ||
      msg.startsWith("No access_token")
  }
}
