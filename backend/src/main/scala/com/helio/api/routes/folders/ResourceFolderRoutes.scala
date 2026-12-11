package com.helio.api.routes.folders

import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.routes.ServiceResponse
import com.helio.api.protocols.folders._
import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.domain.model.{AuthenticatedUser, FolderKind}
import com.helio.services.folders.ResourceFolderService
import spray.json._

import scala.concurrent.ExecutionContext

/** `/api/{source,pipeline,connector}-folders` CRUD and `PUT /api/{data-sources,pipelines,connectors}/:id/folder`
 *  (HEL-2035): one implementation, parameterised by [[FolderKind]]. Thin HTTP shell over [[ResourceFolderService]].
 *  Mounted before the resource routes; its move paths are exact `path` matches (never prefixes), so they shadow nothing
 *  and are not charged to the source-fetch limiter that sits inside `data-sources`. */
class ResourceFolderRoutes(service: ResourceFolderService, user: AuthenticatedUser)(implicit ec: ExecutionContext)
    extends JsonProtocols {

  private def itemSegment(kind: FolderKind): String = kind match {
    case FolderKind.Source    => "data-sources"
    case FolderKind.Pipeline  => "pipelines"
    case FolderKind.Connector => "connectors"
  }

  private def folders(kind: FolderKind): Route =
    pathPrefix(s"${kind.urlSegment}-folders") {
      concat(
        pathEndOrSingleSlash {
          concat(
            get {
              onSuccess(service.list(kind, user)) { case (fs, as) =>
                complete(ResourceFolderListResponse.fromDomain(fs, as))
              }
            },
            post {
              entity(as[CreateResourceFolderRequest]) { req =>
                ServiceResponse.run(service.create(kind, req.name, user))(f =>
                  StatusCodes.Created -> ResourceFolderResponse.fromDomain(f)
                )
              }
            }
          )
        },
        path(Segment) { id =>
          concat(
            patch {
              entity(as[UpdateResourceFolderRequest]) { req =>
                ServiceResponse.run(service.update(kind, id, req.name, req.collapsed, user))(
                  ResourceFolderResponse.fromDomain
                )
              }
            },
            delete {
              ServiceResponse.runNoContent(service.delete(kind, id, user))
            }
          )
        }
      )
    }

  /** `{folderId: string | null}`: the key must be present (null unfiles), so the body is read as raw JSON. */
  private def move(kind: FolderKind): Route =
    path(itemSegment(kind) / Segment / "folder") { itemId =>
      put {
        entity(as[JsValue]) {
          case JsObject(fields) if fields.contains("folderId") && fields.size == 1 =>
            val folderId: Either[String, Option[String]] = fields("folderId") match {
              case JsNull      => Right(None)
              case JsString(s) => Right(Some(s))
              case _           => Left("folderId must be a string or null")
            }
            folderId match {
              case Left(message) => complete(StatusCodes.BadRequest, ErrorResponse(message))
              case Right(folder) => ServiceResponse.runNoContent(service.move(kind, itemId, folder, user))
            }
          case _ => complete(StatusCodes.BadRequest, ErrorResponse("Body must be {\"folderId\": string | null}"))
        }
      }
    }

  val routes: Route = concat(FolderKind.all.flatMap(kind => Vector(folders(kind), move(kind))): _*)
}
