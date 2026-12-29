package com.helio.api.routes.sources

import com.helio.api.http.BodyDecodeErrors
import com.helio.api.routes.ServiceResponse
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.{Directives, MalformedRequestContentRejection, RejectionHandler, RequestEntityExpectedRejection, Route, UnsupportedRequestContentTypeRejection}
import com.helio.api._
import com.helio.api.protocols.IdParsing.ConnectorIdSegment
import com.helio.api.protocols.sources.{CompletionLookupRequest, CompletionRequest, CompletionTokenResponse, CreatePendingConnectorRequest, PendingConnectorAuthShapeResponse}
import com.helio.domain.connectors.{AuthorizationCodeRules, ClientCredentialsRules, ConnectorAuthShape, SecretDestination, SignInRules}
import com.helio.domain.model.AuthenticatedUser
import com.helio.services.sources.ConnectorCompletionService
import spray.json._

import scala.concurrent.ExecutionContextExecutor
import scala.util.{Failure, Success, Try}

/** `POST /api/connectors/completion` (submit) and `POST /api/connectors/completion/lookup` (read the pending
 *  Connector's intended auth shape) -- anonymous/optional-auth (HEL-955 design.md D5). Mounted by
 *  `ApiRoutes` behind `authDirectives.completionIdentity` (HEL-1923), so it stays behind rate-limiting and CSRF but
 *  does not require a session -- that's the whole point of an out-of-band handoff. A stale or revoked session
 *  credential counts as no session; a valid one is still checked against ownership.
 *
 *  HEL-1010: the token travels in the request BODY of both operations and no completion route reads a query string
 *  (the former `GET ...?token=` is removed; a request to it falls through to `authenticate`), so the token is never in
 *  a request URI an access log, proxy or APM would record. `CompletionTokenNoLogSinkSpec` enforces that mechanically.
 *  Its reach is the application's own log sinks over the real route tree; server-level network-byte logging and
 *  anything outside the process are outside it. */
final class ConnectorCompletionRoutes(
    completionService: ConnectorCompletionService,
    userOpt: Option[AuthenticatedUser],
    // HEL-2275: shown for an authorization-code Connector, to register with the provider.
    redirectAddress: Option[String] = None
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val executionContext: ExecutionContextExecutor = system.executionContext

  /** HEL-1010 D4a: a malformed body must never be echoed back. Pekko's `MalformedRequestContentRejection` text carries
   *  spray-json's whole offending input line, which for a body `{"token":"<t>"` would put the token in the `400`.
   *  Every entity/content rejection on a completion path becomes one fixed message that interpolates no request
   *  content; every other rejection (e.g. the `MethodRejection` of a removed `GET`) is deliberately left unhandled so
   *  it passes through to `authenticate` as before. */
  private val malformedBodyHandler: RejectionHandler =
    RejectionHandler
      .newBuilder()
      .handle {
        case _: MalformedRequestContentRejection | _: UnsupportedRequestContentTypeRejection | RequestEntityExpectedRejection =>
          complete(StatusCodes.BadRequest, ErrorResponse(ConnectorCompletionRoutes.MalformedBodyMessage))
      }
      .result()

  val routes: Route =
    concat(
      path("connectors" / "completion") {
        handleRejections(malformedBodyHandler) {
          post {
            entity(as[CompletionRequest]) { request =>
              ServiceResponse.runNoContent(completionService.complete(request.token, request.credential, userOpt))
            }
          }
        }
      },
      // HEL-955 evaluation-1.md CR4: backs the completion page's form -- lets it render from the pending Connector's
      // actual intended auth shape (design.md D9) instead of asking the human to guess-and-discard a selection. Same
      // body-carried token as the submit, never the credential (there isn't one yet), same byte-identical refusal.
      path("connectors" / "completion" / "lookup") {
        handleRejections(malformedBodyHandler) {
          post {
            entity(as[CompletionLookupRequest]) { request =>
              ServiceResponse.run(completionService.describePending(request.token, userOpt)) { case (shape, destination, apiDestination) =>
                val code = shape.authorizationCode.filter(_ => shape.authType == AuthorizationCodeRules.AuthType)
                PendingConnectorAuthShapeResponse(shape.authType, shape.apiKeyName, shape.apiKeyPlacement, destination,
                  shape.signInSettings.map(_.clientId), apiDestination,
                  code.flatMap(s => SecretDestination.printableOrigin(s.authorizationUrl)), code.flatMap(_ => redirectAddress))
              }
            }
          }
        }
      }
    )
}

object ConnectorCompletionRoutes {

  /** The fixed `400` message for a malformed completion body; never interpolates request content. */
  val MalformedBodyMessage: String = "The request body is malformed."
}

/** `POST /api/connectors/:id/completion-token` -- authenticated, owner-scoped re-mint
 *  (HEL-955 design.md D9). Mounted alongside `ConnectorEntityRoutes` in the authenticated tree. */
final class ConnectorCompletionTokenRoutes(
    completionService: ConnectorCompletionService,
    user: AuthenticatedUser
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val executionContext: ExecutionContextExecutor = system.executionContext

  val routes: Route =
    path("connectors" / ConnectorIdSegment / "completion-token") { id =>
      post {
        ServiceResponse.run(completionService.ownerRemint(id, user)) { minted =>
          CompletionTokenResponse(minted.connectorId.value, minted.rawToken, minted.expiresAt.toString)
        }
      }
    }
}

/** `POST /api/connectors/pending` -- `create_connector`'s credentialed-host path (HEL-955 task
 *  5.1): creates (or re-mints onto, design.md D9) a pending Connector and mints its completion
 *  token in one call. Authenticated -- the agent's own session owns the resulting Connector. */
final class ConnectorPendingRoutes(
    completionService: ConnectorCompletionService,
    user: AuthenticatedUser
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val executionContext: ExecutionContextExecutor = system.executionContext

  val routes: Route =
    path("connectors" / "pending") {
      post {
        entity(as[JsValue]) { json =>
          Try(json.convertTo[CreatePendingConnectorRequest]) match {
            case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
            case Success(request) => mint(request, json.asJsObject)
          }
        }
      }
    }

  private def mint(request: CreatePendingConnectorRequest, body: JsObject): Route = {
    val authShape = ConnectorAuthShape(
      authType        = request.authType,
      apiKeyName      = request.apiKeyName,
      apiKeyPlacement = request.apiKeyPlacement
    )
    // HEL-595 D7: a sign-in request is validated as the client sent it, so a key it must not carry (a pasted secret) is a 400
    // instead of being dropped by the decoder. Every other auth type keeps ignoring unknown keys.
    val signIn = SignInRules.isSignInType(request.authType) || request.clientCredentials.isDefined || request.authorizationCode.isDefined
    val unknown = if (signIn) body.fields.keys.toVector.sorted.find(!CreatePendingConnectorRequest.Fields(_)) else None
    val rawConfig =
      if (signIn) Some(JsObject(body.fields.filter { case (k, _) => ConnectorPendingRoutes.ConfigFields(k) })) else None
    val signInType =
      if (request.authType == AuthorizationCodeRules.AuthType) AuthorizationCodeRules.AuthType else ClientCredentialsRules.AuthType
    unknown match {
      case Some(key) => complete(StatusCodes.BadRequest, ErrorResponse(s"$key is not accepted for authType '$signInType'"))
      case None =>
        ServiceResponse.run(completionService.createOrRemintPending(request.name, request.kind, request.baseUrl, authShape, user, rawConfig)) {
          minted => CompletionTokenResponse(minted.connectorId.value, minted.rawToken, minted.expiresAt.toString)
        }
    }
  }
}

object ConnectorPendingRoutes {
  /** The body's fields that describe the Connector's `config`. */
  private val ConfigFields = Set("authType", "apiKeyName", "apiKeyPlacement", "clientCredentials", "authorizationCode")
}
