package com.helio.services.folders

import com.helio.domain.model.{AuthenticatedUser, FolderKind, ResourceFolder, ResourceFolderAssignment}
import com.helio.infrastructure.persistence.folders.ResourceFolderRepository
import com.helio.services.ServiceError
import com.helio.services.auth.AccessChecker

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** Per-user folders for sources, pipelines and connectors (HEL-2035). Folders are private to their creator; filing an
 *  item needs only that the caller can see it under its existing rules (a pipeline: owner, editor or viewer; a source or
 *  connector: the owner) and never changes the item or any grant. Every refusal is the same 404. */
final class ResourceFolderService(repo: ResourceFolderRepository, accessChecker: AccessChecker)(implicit
    ec: ExecutionContext
) {

  private val NotFoundFolder = ServiceError.NotFound("Folder not found")
  private val NotFoundItem   = ServiceError.NotFound("Not found")
  private val duplicate      = ServiceError.Conflict("A folder with that name already exists")

  private def parseId(raw: String): Option[String] = Try(UUID.fromString(raw).toString).toOption

  private def normalizeName(raw: String): Either[ServiceError, String] = {
    val trimmed = raw.trim
    if (trimmed.isEmpty || trimmed.length > ResourceFolderService.MaxNameLength)
      Left(ServiceError.BadRequest(s"Folder name must be 1..${ResourceFolderService.MaxNameLength} characters"))
    else Right(trimmed)
  }

  def list(
      kind: FolderKind,
      user: AuthenticatedUser
  ): Future[(Vector[ResourceFolder], Vector[ResourceFolderAssignment])] =
    repo.list(user.id, kind)

  def create(kind: FolderKind, rawName: String, user: AuthenticatedUser): Future[Either[ServiceError, ResourceFolder]] =
    normalizeName(rawName) match {
      case Left(err)   => Future.successful(Left(err))
      case Right(name) => repo.create(user.id, kind, name).map(_.left.map(_ => duplicate))
    }

  def update(
      kind: FolderKind,
      rawId: String,
      rawName: Option[String],
      collapsed: Option[Boolean],
      user: AuthenticatedUser
  ): Future[Either[ServiceError, ResourceFolder]] =
    parseId(rawId) match {
      case None => Future.successful(Left(NotFoundFolder))
      case Some(id) =>
        val name: Either[ServiceError, Option[String]] = rawName match {
          case None    => Right(None)
          case Some(n) => normalizeName(n).map(Some(_))
        }
        if (rawName.isEmpty && collapsed.isEmpty)
          Future.successful(Left(ServiceError.BadRequest("Nothing to update: supply name and/or collapsed")))
        else
          name match {
            case Left(err) => Future.successful(Left(err))
            case Right(n) =>
              repo.update(user.id, kind, id, n, collapsed).map {
                case Left(_)             => Left(duplicate)
                case Right(None)         => Left(NotFoundFolder)
                case Right(Some(folder)) => Right(folder)
              }
          }
    }

  def delete(kind: FolderKind, rawId: String, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    parseId(rawId) match {
      case None => Future.successful(Left(NotFoundFolder))
      case Some(id) =>
        repo.delete(user.id, kind, id).map(removed => if (removed) Right(()) else Left(NotFoundFolder))
    }

  /** Whether the caller may file this item (and the id is well formed for the kind's id type). */
  private def canSee(kind: FolderKind, itemId: String, user: AuthenticatedUser): Future[Boolean] =
    kind match {
      case FolderKind.Pipeline =>
        accessChecker.requireAccess("pipeline", itemId, Some(user), NotFoundItem.message).map(_.isRight)
      case FolderKind.Source =>
        repo.ownsItem(user.id, kind, itemId)
      case FolderKind.Connector =>
        parseId(itemId) match {
          case None     => Future.successful(false)
          case Some(id) => repo.ownsItem(user.id, kind, id)
        }
    }

  /** `folderId = None` unfiles. 404 when the item is not visible to the caller or the folder is not theirs (of this kind). */
  def move(
      kind: FolderKind,
      itemId: String,
      folderId: Option[String],
      user: AuthenticatedUser
  ): Future[Either[ServiceError, Unit]] =
    canSee(kind, itemId, user).flatMap {
      case false => Future.successful(Left(NotFoundItem))
      case true =>
        val itemKey = if (kind == FolderKind.Connector) parseId(itemId).getOrElse(itemId) else itemId
        folderId match {
          case None => repo.assign(user.id, kind, itemKey, None).map(_ => Right(()))
          case Some(raw) =>
            parseId(raw) match {
              case None => Future.successful(Left(NotFoundFolder))
              case Some(id) =>
                repo.folderExists(user.id, kind, id).flatMap {
                  case false => Future.successful(Left(NotFoundFolder))
                  case true  => repo.assign(user.id, kind, itemKey, Some(id)).map(_ => Right(()))
                }
            }
        }
    }
}

object ResourceFolderService {
  val MaxNameLength: Int = 80
}
