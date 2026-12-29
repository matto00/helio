package com.helio.api.routes.sources

import com.helio.api.http.BodyDecodeErrors
import com.helio.api.routes.ServiceResponse
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.{StatusCode, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api._
import com.helio.api.protocols.IdParsing.ConnectorIdSegment
import com.helio.domain.model._
import com.helio.services.ServiceError
import com.helio.services.oauth.ConnectorSignInStatus
import com.helio.services.sources.ConnectorEntityService
import spray.json._

import scala.concurrent.{ExecutionContextExecutor, Future}
import scala.util.{Failure, Success, Try}

/** Thin HTTP shell for `/api/connectors` (HEL-821) -- the Connector *entity*
 *  CRUD surface. Distinct from [[ConnectorRoutes]] (`GET /api/connector-types`,
 *  HEL-484/825): that class is untouched, this one is new and separately
 *  named (design.md Decision 7). All logic in [[ConnectorEntityService]]. */
final class ConnectorEntityRoutes(
    connectorService: ConnectorEntityService,
    user: AuthenticatedUser,
    // HEL-2275: the sign-in status of the listed Connectors that have one.
    signInStatuses: Seq[Connector] => Future[Map[String, ConnectorSignInStatus]] = _ => Future.successful(Map.empty)
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val executionContext: ExecutionContextExecutor = system.executionContext

  /** Field names task 3.3 / design.md Decision 3 rejects on update -- a
   *  request that includes any of these is refused with 400 rather than
   *  silently ignored, so a caller can never believe a credential rotation
   *  happened via PATCH when it didn't. */
  private val forbiddenUpdateFields = Set("credential", "secret", "credentialValue", "apiKey", "password")

  private def metas(connectors: Seq[(Connector, Int)]): Future[Vector[ConnectorMeta]] =
    signInStatuses(connectors.map(_._1)).map(statuses =>
      connectors.toVector.map { case (c, count) => ConnectorMeta.fromDomain(c, count).copy(signIn = statuses.get(c.id.value)) })

  private def completeMeta(result: Future[Either[ServiceError, (Connector, Int)]], status: StatusCode = StatusCodes.OK): Route =
    ServiceResponse.runWith(result)(found => onSuccess(metas(Seq(found)))(m => complete(status -> m.head)))

  val routes: Route =
    pathPrefix("connectors") {
      concat(
        pathEndOrSingleSlash {
          concat(
            get {
              onSuccess(connectorService.findAll(user).flatMap(metas))(items => complete(ConnectorsResponse(items)))
            },
            post {
              entity(as[CreateConnectorRequest]) { request =>
                // A brand-new Connector has no dependents yet -- 0 is factual, not a stub.
                completeMeta(connectorService.create(request, user).map(_.map(_ -> 0)), StatusCodes.Created)
              }
            }
          )
        },
        path(ConnectorIdSegment) { id =>
          concat(
            get {
              completeMeta(connectorService.findById(id, user))
            },
            patch {
              entity(as[JsValue]) { json =>
                val presentForbidden = json.asJsObject.fields.keySet.intersect(forbiddenUpdateFields)
                if (presentForbidden.nonEmpty)
                  complete(
                    StatusCodes.BadRequest,
                    ErrorResponse(
                      s"Credential rotation is not supported via update; got forbidden field(s): ${presentForbidden.mkString(", ")}"
                    )
                  )
                else
                  Try(json.convertTo[UpdateConnectorRequest]) match {
                    case Success(request) => completeMeta(connectorService.update(id, request, user))
                    case Failure(e) =>
                      complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
                  }
              }
            },
            delete {
              ServiceResponse.runNoContent(connectorService.delete(id, user))
            }
          )
        },
        path(ConnectorIdSegment / "credential") { id =>
          put {
            entity(as[JsValue]) { json =>
              Try(json.convertTo[RotateConnectorCredentialRequest]) match {
                case Success(request) if request.credential.trim.isEmpty =>
                  complete(StatusCodes.BadRequest, ErrorResponse("credential is required"))
                case Success(request) =>
                  completeMeta(connectorService.rotateCredential(id, request.credential, user, request.baseUrl, request.expectedBaseUrl,
                    request.clientCredentials, request.expectedTokenUrl, request.authorizationCode))
                case Failure(e) =>
                  complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
              }
            }
          }
        }
      )
    }
}
