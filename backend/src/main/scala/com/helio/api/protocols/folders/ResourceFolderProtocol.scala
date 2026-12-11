package com.helio.api.protocols.folders

import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import com.helio.domain.model.{ResourceFolder, ResourceFolderAssignment}
import spray.json._

final case class ResourceFolderResponse(id: String, name: String, collapsed: Boolean, createdAt: String)
final case class ResourceFolderAssignmentResponse(itemId: String, folderId: String)
final case class ResourceFolderListResponse(
    folders: Vector[ResourceFolderResponse],
    assignments: Vector[ResourceFolderAssignmentResponse]
)
final case class CreateResourceFolderRequest(name: String)
final case class UpdateResourceFolderRequest(name: Option[String], collapsed: Option[Boolean])

object ResourceFolderResponse {
  def fromDomain(f: ResourceFolder): ResourceFolderResponse =
    ResourceFolderResponse(f.id, f.name, f.collapsed, f.createdAt.toString)
}

object ResourceFolderListResponse {
  def fromDomain(
      folders: Vector[ResourceFolder],
      assignments: Vector[ResourceFolderAssignment]
  ): ResourceFolderListResponse =
    ResourceFolderListResponse(
      folders.map(ResourceFolderResponse.fromDomain),
      assignments.map(a => ResourceFolderAssignmentResponse(a.itemId, a.folderId))
    )
}

trait ResourceFolderProtocol extends SprayJsonSupport with DefaultJsonProtocol {
  implicit val resourceFolderResponseFormat: RootJsonFormat[ResourceFolderResponse] =
    jsonFormat4(ResourceFolderResponse.apply)
  implicit val resourceFolderAssignmentResponseFormat: RootJsonFormat[ResourceFolderAssignmentResponse] =
    jsonFormat2(ResourceFolderAssignmentResponse.apply)
  implicit val resourceFolderListResponseFormat: RootJsonFormat[ResourceFolderListResponse] =
    jsonFormat2(ResourceFolderListResponse.apply)
  implicit val createResourceFolderRequestFormat: RootJsonFormat[CreateResourceFolderRequest] =
    jsonFormat1(CreateResourceFolderRequest.apply)
  implicit val updateResourceFolderRequestFormat: RootJsonFormat[UpdateResourceFolderRequest] =
    jsonFormat2(UpdateResourceFolderRequest.apply)
}
