package com.helio.domain.model

import java.time.Instant

/** HEL-2035: which kind of item a per-user resource folder holds. One implementation serves all three kinds; each
 *  kind names its URL segment, its `resource_folders.kind` value, the assignment column holding its item id and the SQL
 *  cast that column needs. */
sealed abstract class FolderKind(
    val urlSegment: String,
    val dbKind: String,
    val itemColumn: String,
    val itemTable: String,
    val itemCast: String
)

object FolderKind {
  case object Source    extends FolderKind("source", "source", "data_source_id", "data_sources", "")
  case object Pipeline  extends FolderKind("pipeline", "pipeline", "pipeline_id", "pipelines", "")
  case object Connector extends FolderKind("connector", "connector", "connector_id", "connectors", "::uuid")

  val all: Vector[FolderKind] = Vector(Source, Pipeline, Connector)
}

/** A per-user folder of one kind (`resource_folders`, V158). `id` is the folder's UUID as text. */
final case class ResourceFolder(id: String, name: String, collapsed: Boolean, createdAt: Instant)

/** A user's private filing of an item they can see into one of their folders of that kind. */
final case class ResourceFolderAssignment(itemId: String, folderId: String)
