package com.helio.infrastructure.persistence.auth

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.account.LiveAccountGuard
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** Repository for `resource_permissions` — the sharing-grant table.
 *
 *  All methods use `withSystemContext` because grant lookups are inherently
 *  cross-user: a caller checks whether ANOTHER user (or anonymous) has a
 *  grant on a resource. Scoping by the caller's own user-id would be
 *  nonsensical. The ACL decision is enforced in the service / directive layer;
 *  this repo is the raw data source.
 *
 *  The `resource_permissions` table has FORCE RLS enabled (V36). All methods
 *  here use `withSystemContext` (helio_privileged BYPASSRLS), which correctly
 *  bypasses those policies. Direct app-pool queries on this table are
 *  fail-closed by the V36 SELECT policy (owner OR named grantee only).
 */
class ResourcePermissionRepository(ctx: DbContext)(implicit ec: ExecutionContext) {

  import ResourcePermissionRepository._

  private val table = TableQuery[ResourcePermissionTable]

  private def rowToDomain(row: ResourcePermissionRow): ResourcePermission =
    ResourcePermission(
      resourceType = row.resourceType,
      resourceId   = row.resourceId,
      granteeId    = row.granteeId.map(id => UserId(id.toString)),
      // Fail-closed default: a stored role string the code does not know reads as the least-privileged Viewer.
      // Unreachable under V16's CHECK (role IN ('viewer', 'editor')); pinned by ResourcePermissionRoleFallbackSpec.
      role         = Role.fromString(row.role).getOrElse(Role.Viewer),
      createdAt    = row.createdAt
    )

  private def domainToRow(p: ResourcePermission): ResourcePermissionRow =
    ResourcePermissionRow(
      resourceType = p.resourceType,
      resourceId   = p.resourceId,
      granteeId    = p.granteeId.map(id => UUID.fromString(id.value)),
      role         = Role.asString(p.role),
      createdAt    = p.createdAt
    )

  /** HEL-562 D4: fails with `AccountClosedException`, writing nothing, when the GRANTER (the resource's owner) or the
   *  GRANTEE has asked to be deleted. */
  def insert(permission: ResourcePermission): Future[ResourcePermission] = {
    val row = domainToRow(permission)
    val id  = permission.resourceId
    val granter =
      if (permission.resourceType == "pipeline") sql"SELECT owner_id::text FROM pipelines WHERE id = $id".as[Option[String]].headOption
      else sql"SELECT owner_id::text FROM dashboards WHERE id = $id".as[Option[String]].headOption
    ctx.withSystemContext(
      granter.flatMap(owner => LiveAccountGuard.whenOpen((owner.flatten.toSeq ++ row.granteeId.map(_.toString)): _*)(table += row))
    ).map(_ => permission)
  }

  def delete(resourceType: String, resourceId: String, granteeId: UserId): Future[Boolean] =
    ctx.withSystemContext(
      table
        .filter(r => r.resourceType === resourceType && r.resourceId === resourceId && r.granteeId === UUID.fromString(granteeId.value))
        .delete
    ).map(_ > 0)

  /** Deletes the public (grantee_id IS NULL) grant on a resource, if any.
   *  `delete`'s `granteeId === UUID.fromString(...)` filter can never match a
   *  NULL grantee_id column, so a public grant needs its own delete path — this
   *  is that path (HEL-910 final-gate CR1). */
  def deletePublic(resourceType: String, resourceId: String): Future[Boolean] =
    ctx.withSystemContext(
      table
        .filter(r => r.resourceType === resourceType && r.resourceId === resourceId && r.granteeId.isEmpty)
        .delete
    ).map(_ > 0)

  def findByResource(resourceType: String, resourceId: String): Future[Vector[ResourcePermission]] =
    ctx.withSystemContext(
      table
        .filter(r => r.resourceType === resourceType && r.resourceId === resourceId)
        .result
    ).map(_.map(rowToDomain).toVector)

  def findGrant(resourceType: String, resourceId: String, granteeId: UserId): Future[Option[ResourcePermission]] =
    ctx.withSystemContext(
      table
        .filter(r =>
          r.resourceType === resourceType &&
          r.resourceId === resourceId &&
          r.granteeId === UUID.fromString(granteeId.value)
        )
        .result
        .headOption
    ).map(_.map(rowToDomain))

  def hasPublicViewerGrant(resourceType: String, resourceId: String): Future[Boolean] =
    ctx.withSystemContext(
      table
        .filter(r =>
          r.resourceType === resourceType &&
          r.resourceId === resourceId &&
          r.granteeId.isEmpty &&
          r.role === "viewer"
        )
        .exists
        .result
    )
}

object ResourcePermissionRepository {
  implicit val instantColumnType: BaseColumnType[Instant] =
    MappedColumnType.base[Instant, Timestamp](
      instant => Timestamp.from(instant),
      ts      => ts.toInstant
    )

  case class ResourcePermissionRow(
      resourceType: String,
      resourceId: String,
      granteeId: Option[UUID],
      role: String,
      createdAt: Instant
  )

  class ResourcePermissionTable(tag: Tag) extends Table[ResourcePermissionRow](tag, "resource_permissions") {
    def resourceType = column[String]("resource_type")
    def resourceId   = column[String]("resource_id")
    def granteeId    = column[Option[UUID]]("grantee_id")
    def role         = column[String]("role")
    def createdAt    = column[Instant]("created_at")

    def * = (resourceType, resourceId, granteeId, role, createdAt).mapTo[ResourcePermissionRow]
  }
}
