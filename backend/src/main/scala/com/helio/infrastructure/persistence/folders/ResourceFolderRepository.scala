package com.helio.infrastructure.persistence.folders

import com.helio.domain.model.{FolderKind, ResourceFolder, ResourceFolderAssignment, UserId}
import com.helio.infrastructure.persistence.DbContext
import org.postgresql.util.PSQLException
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** Per-user folders and filings for sources, pipelines and connectors (`resource_folders` /
 *  `resource_folder_assignments`, V158). Every statement runs in the caller's user context (`withUserContext`) so the
 *  FORCE-RLS owner policies apply, and also filters on `owner_id` and `kind` explicitly (defense in depth). The item
 *  table is joined under the same RLS context, so a filing whose item the caller can no longer see (a revoked pipeline
 *  grant) simply stops being returned. The `#$` splices are constants of [[FolderKind]], never request data. */
class ResourceFolderRepository(ctx: DbContext)(implicit ec: ExecutionContext) {

  import ResourceFolderRepository._

  private type FolderRow = (String, String, Boolean, Timestamp)

  private def toFolder(row: FolderRow): ResourceFolder = ResourceFolder(row._1, row._2, row._3, row._4.toInstant)

  def list(userId: UserId, kind: FolderKind): Future[(Vector[ResourceFolder], Vector[ResourceFolderAssignment])] = {
    val owner = userId.value
    val k     = kind.dbKind
    val folders =
      sql"""SELECT id::text, name, collapsed, created_at FROM resource_folders
            WHERE owner_id = $owner::uuid AND kind = $k ORDER BY created_at, id""".as[FolderRow]
    val assignments =
      sql"""SELECT a.#${kind.itemColumn}::text, a.folder_id::text
            FROM resource_folder_assignments a JOIN #${kind.itemTable} t ON t.id = a.#${kind.itemColumn}
            WHERE a.owner_id = $owner::uuid AND a.kind = $k ORDER BY a.#${kind.itemColumn}""".as[(String, String)]
    ctx.withUserContext(owner)(folders.zip(assignments)).map { case (fs, as) =>
      (fs.map(toFolder), as.map { case (i, f) => ResourceFolderAssignment(i, f) })
    }
  }

  def create(userId: UserId, kind: FolderKind, name: String): Future[Either[DuplicateName.type, ResourceFolder]] = {
    val owner = userId.value
    val id    = UUID.randomUUID().toString
    val k     = kind.dbKind
    ctx.withUserContext(owner)(
      sql"""INSERT INTO resource_folders (id, owner_id, kind, name) VALUES ($id::uuid, $owner::uuid, $k, $name)
            RETURNING id::text, name, collapsed, created_at""".as[FolderRow].head
    ).map(row => Right(toFolder(row)): Either[DuplicateName.type, ResourceFolder])
      .recover { case e: PSQLException if e.getSQLState == UniqueViolation => Left(DuplicateName) }
  }

  /** `Right(None)` when the caller has no such folder of this kind. */
  def update(
      userId: UserId,
      kind: FolderKind,
      folderId: String,
      name: Option[String],
      collapsed: Option[Boolean]
  ): Future[Either[DuplicateName.type, Option[ResourceFolder]]] = {
    val owner = userId.value
    val k     = kind.dbKind
    ctx.withUserContext(owner)(
      sql"""UPDATE resource_folders
            SET name = COALESCE(${name}, name), collapsed = COALESCE(${collapsed}, collapsed), updated_at = NOW()
            WHERE id = $folderId::uuid AND owner_id = $owner::uuid AND kind = $k
            RETURNING id::text, name, collapsed, created_at""".as[FolderRow].headOption
    ).map(row => Right(row.map(toFolder)): Either[DuplicateName.type, Option[ResourceFolder]])
      .recover { case e: PSQLException if e.getSQLState == UniqueViolation => Left(DuplicateName) }
  }

  def delete(userId: UserId, kind: FolderKind, folderId: String): Future[Boolean] = {
    val k = kind.dbKind
    ctx.withUserContext(userId.value)(
      sqlu"DELETE FROM resource_folders WHERE id = $folderId::uuid AND owner_id = ${userId.value}::uuid AND kind = $k"
    ).map(_ > 0)
  }

  def folderExists(userId: UserId, kind: FolderKind, folderId: String): Future[Boolean] = {
    val k = kind.dbKind
    ctx.withUserContext(userId.value)(
      sql"SELECT 1 FROM resource_folders WHERE id = $folderId::uuid AND owner_id = ${userId.value}::uuid AND kind = $k"
        .as[Int].headOption
    ).map(_.isDefined)
  }

  /** True when the caller owns the item (sources and connectors, which are owner-only). Read in the caller's RLS context
   *  with an explicit `owner_id` predicate. */
  def ownsItem(userId: UserId, kind: FolderKind, itemId: String): Future[Boolean] =
    ctx.withUserContext(userId.value)(
      sql"""SELECT 1 FROM #${kind.itemTable}
            WHERE id = $itemId#${kind.itemCast} AND owner_id = ${userId.value}::uuid""".as[Int].headOption
    ).map(_.isDefined)

  /** File the item in `folderId` (replacing any previous filing by this user), or unfile it on `None`. */
  def assign(userId: UserId, kind: FolderKind, itemId: String, folderId: Option[String]): Future[Unit] = {
    val owner = userId.value
    val k     = kind.dbKind
    val col   = kind.itemColumn
    val action = folderId match {
      case Some(folder) =>
        sqlu"""INSERT INTO resource_folder_assignments (owner_id, kind, folder_id, #$col)
               VALUES ($owner::uuid, $k, $folder::uuid, $itemId#${kind.itemCast})
               ON CONFLICT (owner_id, #$col) WHERE #$col IS NOT NULL DO UPDATE SET folder_id = EXCLUDED.folder_id"""
      case None =>
        sqlu"""DELETE FROM resource_folder_assignments
               WHERE owner_id = $owner::uuid AND kind = $k AND #$col = $itemId#${kind.itemCast}"""
    }
    ctx.withUserContext(owner)(action).map(_ => ())
  }
}

object ResourceFolderRepository {
  private val UniqueViolation = "23505"

  /** The caller already has a folder of this kind with this name (case-insensitively). */
  case object DuplicateName
}
