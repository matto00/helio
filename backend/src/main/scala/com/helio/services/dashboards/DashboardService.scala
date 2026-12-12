package com.helio.services.dashboards

import com.helio.services.auth.AccessChecker
import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import com.helio.api.http.RequestValidation
import com.helio.api.protocols.dashboards.{DashboardAppearancePayload, DashboardLayoutPatchPayload, DashboardSnapshotPayload, UpdateDashboardRequest}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.services.dashboards.DashboardServiceValidation._
import com.helio.services.panels.LayoutWritePolicy
import spray.json._

import scala.concurrent.{ExecutionContext, Future}

/** Business logic for `/api/dashboards` CRUD plus snapshot export / import.
 *
 *  Each method returns `Future[Either[ServiceError, A]]`. The HTTP route layer
 *  uses `ServiceResponse.run` to map errors to status codes; the service itself
 *  is Pekko-HTTP-free.
 *
 *  ACL strategy (CS4):
 *
 *  `delete` / `duplicate` — owner-only. Steps:
 *    1. `findById(sharing-aware)` → None = 404 (no existence leak for no-grant users)
 *    2. ownerId != user.id (grantee visible but not owner) → 403
 *    3. owner → proceed
 *
 *  `update` / `exportSnapshot` — sharing-aware with viewer guard. Steps:
 *    1. `findById(sharing-aware)` → None = 404
 *    2. owner → proceed
 *    3. grantee → check role via `accessChecker.requireAccess` → Viewer = 403
 */
final class DashboardService(
    dashboardRepo: DashboardRepository,
    accessChecker: AccessChecker,
    // HEL-477: nullable-optional wiring mirrors the file's other collaborators
    // (see design.md Decision 3) — `null` in a fixture that never asserts on
    // audit rows behaves as "audit disabled", never a NullPointerException,
    // since every call site below guards on it via `audit(...)`.
    auditService: AuditService = null,
    // HEL-910 task 2.1 (design.md Decision 5, Gap A): backs `importSnapshot`'s outputId-existence
    // check. HEL-1295: required, never null (enforced by the `require` below).
    outputRepo: OutputRepository
)(implicit ec: ExecutionContext) {

  require(outputRepo != null, "DashboardService requires an OutputRepository")

  // The concerns split out of this file (HEL-1234); each is built once from this class's own
  // constructor params. Every ACL / `Forbidden` / 404 preamble stays below in this file.
  private val canvasGuard    = new DashboardCanvasUploadGuard(dashboardRepo.imageUploads)
  private val writes         = new DashboardWrites(dashboardRepo, canvasGuard)
  private val layoutRepair   = new DashboardLayoutRepairWrite(dashboardRepo, audit)
  private val snapshotImport = new DashboardSnapshotImport(dashboardRepo, outputRepo, audit, canvasGuard)

  import DashboardService._

  /** Fire-and-forget audit call — a no-op when `auditService` is `null`
   *  (fixtures that don't pass one). HEL-483: `source`/`actor_token_id` come
   *  from the caller's resolved credential via `AuthenticatedUser`. */
  private def audit(action: String, resourceId: Option[String], user: AuthenticatedUser, metadata: JsValue = JsObject.empty): Unit =
    if (auditService != null)
      auditService.record(Some(user.id), user.tokenId, user.source, action, "dashboard", resourceId, metadata)


  def findAll(user: AuthenticatedUser, page: Page): Future[PagedResult[Dashboard]] =
    dashboardRepo.findAll(user.id, page)

  /** The caller's owned dashboards plus those on which they hold a NAMED grant, each with the caller's role (HEL-1785):
   *  what the assistant's workspace context and search read. A public-only grant never matches. */
  def findAllVisible(user: AuthenticatedUser, page: Page): Future[PagedResult[(Dashboard, String)]] =
    dashboardRepo.findAllVisiblePaged(user.id, page)

  /** One dashboard the caller owns or holds a named grant on, with their role; `NotFound` (the same message as an
   *  unknown id) for a stranger, a public-only or share-token visitor, or a missing dashboard (HEL-1785). */
  def findVisibleWithRole(id: DashboardId, user: AuthenticatedUser): Future[Either[ServiceError, (Dashboard, String)]] =
    dashboardRepo.findVisibleWithRole(id, user.id).map {
      case Some(found) => Right(found)
      case None        => Left(ServiceError.NotFound("Dashboard not found"))
    }

  /** The list route's page of dashboards plus their `hasPipelineFedPanels` flag (HEL-1646), computed in one
   *  extra query for the page, and the caller's `accessRole` (HEL-1773). `includeShared = false` is the original
   *  owner-only list (every item `owner`); `true` adds the dashboards the caller holds a named grant on.
   *  Separate from `findAll` so its other callers (assistant, search) pay nothing and stay owner-only. */
  def findAllWithPipelineFedFlag(user: AuthenticatedUser, page: Page, includeShared: Boolean = false): Future[PagedResult[DashboardListItem]] = {
    val pageF: Future[PagedResult[(Dashboard, String)]] =
      if (includeShared) dashboardRepo.findAllVisiblePaged(user.id, page)
      else findAll(user, page).map(r => r.copy(items = r.items.map(d => (d, DashboardRepository.AccessRoleOwner))))
    pageF.flatMap { result =>
      outputRepo.pipelineFedDashboardIds(result.items.map(_._1.id)).map { fed =>
        result.copy(items = result.items.map { case (d, role) => DashboardListItem(d, fed.contains(d.id), role) })
      }
    }
  }

  /** Owner-scoped single-resource read (HEL-661 design.md D3), over `DashboardRepository.findByIdOwned`. Since
   *  HEL-1785 the assistant's `getResource` no longer uses it (it reads `findVisibleWithRole`, owner plus named
   *  grant); it stays owner-only for its other callers. */
  def findById(id: DashboardId, user: AuthenticatedUser): Future[Either[ServiceError, Dashboard]] =
    dashboardRepo.findByIdOwned(id, user).map {
      case Some(d) => Right(d)
      case None    => Left(ServiceError.NotFound("Dashboard not found"))
    }

  /** Create a dashboard, or — when `request.ifExists = Some("return")`
   *  (HEL-363 D3) — return an existing same-owner, case-insensitive/trimmed
   *  name match instead of creating a duplicate. Returns `(dashboard,
   *  created)`: `created = true` for a fresh insert (route → 201), `false`
   *  for a returned existing match (route → 200).
   *
   *  App-level check-then-insert, no DB uniqueness constraint (design.md D3):
   *  when `ifExists` is absent this performs NO lookup at all — byte-for-byte
   *  the same single insert as before this change, no new failure mode. The
   *  lookup-then-insert is NOT atomic (no constraint backs it) — two
   *  concurrent calls that both miss an existing match can both insert,
   *  yielding two same-named dashboards; accepted for v1 (design.md D4),
   *  since `helio-news`'s real usage is one serial call per rebuild. */
  def create(request: CreateDashboardInput, user: AuthenticatedUser): Future[(Dashboard, Boolean)] = {
    val name = RequestValidation.normalizeDashboardName(request.name)
    val resultF: Future[(Dashboard, Boolean)] = request.ifExists match {
      case Some("return") =>
        dashboardRepo.findByNameOwned(name, user.id).flatMap {
          case Some(existing) => Future.successful((existing, false))
          case None           => writes.insertNew(name, request.tag, user).map((_, true))
        }
      case _ =>
        writes.insertNew(name, request.tag, user).map((_, true))
    }
    resultF.map { case (dashboard, created) =>
      // HEL-477 design.md Decision 2: only the fresh-insert branch (`created
      // = true`) fires the audit call — a `(existing, false)` return created
      // nothing, so there is nothing to audit.
      if (created) audit("dashboard.create", Some(dashboard.id.value), user)
      (dashboard, created)
    }
  }

  /** Owner-only delete.
   *  - No access (no grant) → 404 (no existence leak)
   *  - Grantee visible but not owner → 403
   *  - Owner → 204 */
  def delete(dashboardId: DashboardId, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    deleteInternal(dashboardId, user).map {
      case r @ Right(_) =>
        // HEL-477: DB-level cascade deletes the dashboard's panels — no
        // separate panel.delete rows are emitted for those (design.md
        // Decision 7); only this one dashboard.delete call is recorded.
        audit("dashboard.delete", Some(dashboardId.value), user)
        r
      case l => l
    }

  /** HEL-477 design.md Decision 10 — identical logic to the public [[delete]]
   *  above, but NEVER calls `AuditService.record`. Rollback-only: do not call
   *  from a route. `DashboardProposalService.createAll`'s rollback branch
   *  uses this instead of the public `delete` so a failed proposal apply
   *  doesn't write a false `dashboard.delete` for a dashboard that, from the
   *  caller's perspective, never came into existence (a failed mutation
   *  never claims to have happened — Decision 2). */
  private[services] def deleteInternal(dashboardId: DashboardId, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    dashboardRepo.findById(dashboardId, Some(user)).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound("Dashboard not found")))
      case Some(d) if d.ownerId != user.id =>
        Future.successful(Left(ServiceError.Forbidden(DashboardAccessMessages.OwnerOnlyDelete)))
      case Some(_) =>
        dashboardRepo.delete(dashboardId).map {
          case true  => Right(())
          case false => Left(ServiceError.NotFound("Dashboard not found"))
        }
    }

  /** Owner-only duplicate.
   *  - No access → 404
   *  - Grantee → 403
   *  - Owner → 201 */
  def duplicate(
      dashboardId: DashboardId,
      user: AuthenticatedUser
  ): Future[Either[ServiceError, (Dashboard, Vector[Panel])]] =
    dashboardRepo.findById(dashboardId, Some(user)).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound("Dashboard not found")))
      case Some(d) if d.ownerId != user.id =>
        Future.successful(Left(ServiceError.Forbidden()))
      case Some(source) =>
        // HEL-2083 D2: the copy keeps the source's canvas, so it is checked against the owner it is stored under.
        canvasGuard.check(source.appearance.canvas, source.ownerId).flatMap {
          case Left(message) => Future.successful(Left(ServiceError.BadRequest(message)))
          case Right(_) =>
            dashboardRepo.duplicate(dashboardId, user.id).map {
              case None        => Left(ServiceError.NotFound("Dashboard not found"))
              case Some(value @ (newDashboard, _)) =>
                // HEL-477 design.md Decision 7: exactly one dashboard.duplicate
                // row — the copied panels do NOT each additionally emit
                // panel.create.
                audit(
                  "dashboard.duplicate",
                  Some(newDashboard.id.value),
                  user,
                  JsObject("sourceDashboardId" -> JsString(dashboardId.value))
                )
                Right(value)
            }
        }
    }

  /** Sharing-aware PATCH. Owner and editor grantees may update.
   *  - No access → 404
   *  - Owner → proceed
   *  - Grantee: role check via `accessChecker.requireAccess` → Viewer = 403, Editor = proceed */
  def update(
      dashboardId: DashboardId,
      request: UpdateDashboardRequest,
      user: AuthenticatedUser,
      layoutPolicy: LayoutWritePolicy = LayoutWritePolicy.Validate
  ): Future[Either[ServiceError, Dashboard]] = {
    val resultF: Future[Either[ServiceError, Dashboard]] = validateDashboardUpdateRequest(request) match {
      case Left(error) =>
        Future.successful(Left(ServiceError.BadRequest(error)))
      case Right((nameOpt, appearanceOpt, layoutOpt)) =>
        dashboardRepo.findById(dashboardId, Some(user)).flatMap {
          case None =>
            Future.successful(Left(ServiceError.NotFound("Dashboard not found")))
          case Some(existing) if existing.ownerId == user.id =>
            writes.applyUpdate(dashboardId, existing, DashboardWrites.Fields(nameOpt, appearanceOpt, layoutOpt, request.expectedLayoutVersion), layoutPolicy, user)
          case Some(existing) =>
            // Non-owner grantee: check role before allowing mutation.
            accessChecker.requireAccess("dashboard", dashboardId.value, Some(user), "Dashboard not found").flatMap {
              case Left(err)                        => Future.successful(Left(err))
              case Right(ResourceAccess.Viewer)     => Future.successful(Left(ServiceError.Forbidden(DashboardAccessMessages.ViewOnly)))
              case Right(_)                         => writes.applyUpdate(dashboardId, existing, DashboardWrites.Fields(nameOpt, appearanceOpt, layoutOpt, request.expectedLayoutVersion), layoutPolicy, user)
            }
        }
    }
    resultF.map {
      case r @ Right(_) =>
        audit("dashboard.update", Some(dashboardId.value), user)
        r
      case l => l
    }
  }



  /** HEL-2084 D1: the one appearance check a write that has not happened yet can run (a dashboard proposal at validate):
   *  the PATCH path's decode ([[DashboardServiceValidation.checkProposalAppearance]]) then the same upload-ownership guard
   *  `update` applies, against `owner` (the user the dashboard will be created for). A refusal is the PATCH route's `400`. */
  def checkAppearance(appearance: DashboardAppearancePayload, owner: UserId): Future[Either[ServiceError, Unit]] =
    checkProposalAppearance(appearance) match {
      case Left(message) => Future.successful(Left(ServiceError.BadRequest(message)))
      case Right(a)      => canvasGuard.check(a.canvas, owner).map(_.left.map(ServiceError.BadRequest(_)))
    }

  /** Owner-only stored-layout repair (HEL-1233; see [[DashboardLayoutRepair]]). Ownership is
   *  decided here from the stored row, never from the request: no access -> 404, visible but not
   *  the owner (any grant role, editors included although PATCH admits them) -> 403. Writes only
   *  the layout, compare-and-set against what was read, so a concurrent change wins with 409. */
  def repairLayout(
      dashboardId: DashboardId,
      patchPayload: DashboardLayoutPatchPayload,
      user: AuthenticatedUser
  ): Future[Either[ServiceError, Dashboard]] =
    dashboardRepo.findById(dashboardId, Some(user)).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound("Dashboard not found")))
      case Some(d) if d.ownerId != user.id =>
        Future.successful(Left(ServiceError.Forbidden()))
      case Some(existing) =>
        layoutRepair.repairOwned(dashboardId, existing, patchPayload, user)
    }

  /** Sharing-aware export. Owner and editor grantees may export.
   *  - No access → 404
   *  - Owner → proceed
   *  - Grantee: role check → Viewer = 403, Editor = proceed */
  def exportSnapshot(
      dashboardId: DashboardId,
      user: AuthenticatedUser
  ): Future[Either[ServiceError, DashboardSnapshotPayload]] =
    dashboardRepo.findById(dashboardId, Some(user)).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound("Dashboard not found")))
      case Some(d) if d.ownerId == user.id =>
        dashboardRepo.exportSnapshot(dashboardId).map {
          case None        => Left(ServiceError.NotFound("Dashboard not found"))
          case Some(value) => Right(value)
        }
      case Some(_) =>
        accessChecker.requireAccess("dashboard", dashboardId.value, Some(user), "Dashboard not found").flatMap {
          case Left(err)                    => Future.successful(Left(err))
          case Right(ResourceAccess.Viewer) => Future.successful(Left(ServiceError.Forbidden(DashboardAccessMessages.ViewOnly)))
          case Right(_) =>
            dashboardRepo.exportSnapshot(dashboardId).map {
              case None        => Left(ServiceError.NotFound("Dashboard not found"))
              case Some(value) => Right(value)
            }
        }
    }

  def importSnapshot(
      payload: DashboardSnapshotPayload,
      user: AuthenticatedUser
  ): Future[Either[ServiceError, (Dashboard, Vector[Panel])]] =
    snapshotImport.importSnapshot(payload, user)
}

object DashboardService {

  /** One row of the dashboard list route: the dashboard, its `hasPipelineFedPanels` flag and the caller's role. */
  final case class DashboardListItem(dashboard: Dashboard, hasPipelineFedPanels: Boolean, accessRole: String)

  /** Inputs accepted by `create`. A small wrapper instead of leaking the
   *  protocol-level `CreateDashboardRequest` to keep the service signature
   *  independent of the HTTP protocol types. `ifExists` defaults to `None`
   *  so every pre-HEL-363 positional call site (`CreateDashboardInput(name)`)
   *  keeps compiling unchanged. */
  final case class CreateDashboardInput(
      name: Option[String],
      ifExists: Option[String] = None,
      // HEL-907 evaluator-1 CR3: appended last, defaulted, so every
      // pre-existing positional `CreateDashboardInput(...)` call site keeps
      // compiling unchanged.
      tag: Option[String] = None
  )

  /** Validate a snapshot payload at import time.
   *  Forwarding def — keeps the external call path `DashboardService.validateSnapshotPayload`
   *  stable for tests while the implementation lives in [[DashboardServiceValidation]]. */
  def validateSnapshotPayload(payload: DashboardSnapshotPayload): Either[String, Unit] =
    DashboardServiceValidation.validateSnapshotPayload(payload)
}
