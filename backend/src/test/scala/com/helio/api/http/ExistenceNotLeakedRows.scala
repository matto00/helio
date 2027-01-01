package com.helio.api.http

import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpMethod, HttpMethods}
import org.apache.pekko.http.scaladsl.server.Directives.mapRequest
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import java.nio.file.{Files, Path, Paths}
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._

/** HEL-1976: the probe table and the completeness-guard helpers of [[ExistenceNotLeakedRoutesSpec]], moved verbatim out of its
 *  companion object (renamed `ExistenceNotLeakedRows` so the spec file stays under the length limit). */
object ExistenceNotLeakedRows {

  sealed trait Target
  case object Dashboard extends Target
  case object Panel     extends Target
  case object Pipeline  extends Target
  case object Step      extends Target
  case object OutputT   extends Target
  /** HEL-2052: the seeded `output` panel bound to the seeded Output (resolves to `Seeded.outputPanelId`). */
  case object OutputPanelT extends Target

  /** `{id}` is the probed resource id (real vs random); `{dash}` is the seeded dashboard id. */
  final case class Row(
      name: String,
      method: HttpMethod,
      path: String,
      target: Target,
      sites: Set[String],
      body: Option[String] = None,
      ownerControl: Boolean = true,
      // HEL-1249: seed [[SeededRunId]] into the PipelineRunCache, bound to the seeded pipeline
      seedRun: Boolean = false,
      // "kind:op" pairs of POST /patch-sets/{apply,preview} this row exercises (per-kind guard)
      patchKinds: Set[String] = Set.empty
  )

  /** HEL-1249: fixed run id seeded into the PipelineRunCache for `seedRun` rows. */
  val SeededRunId = "run-hel1249-seeded"

  private val AnyUuid   = "00000000-0000-0000-0000-000000000001"
  private val Json      = (s: String) => Some(s)

  val rows: Vector[Row] = Vector(
    // requireOwnerOnly -- dashboard permissions / share tokens
    Row("GET dashboard permissions", HttpMethods.GET, "/api/dashboards/{id}/permissions", Dashboard, Set("PermissionService.scala")),
    Row("POST dashboard permissions", HttpMethods.POST, "/api/dashboards/{id}/permissions", Dashboard, Set("PermissionService.scala"),
      Json(s"""{"granteeId":"$AnyUuid","role":"viewer"}"""), ownerControl = false),
    Row("DELETE dashboard public permission", HttpMethods.DELETE, "/api/dashboards/{id}/permissions/public", Dashboard, Set("PermissionService.scala"), ownerControl = false),
    Row("DELETE dashboard grantee permission", HttpMethods.DELETE, s"/api/dashboards/{id}/permissions/$AnyUuid", Dashboard, Set("PermissionService.scala"), ownerControl = false),
    Row("GET share tokens", HttpMethods.GET, "/api/dashboards/{id}/share-tokens", Dashboard, Set("ShareTokenService.scala")),
    Row("POST share tokens", HttpMethods.POST, "/api/dashboards/{id}/share-tokens", Dashboard, Set("ShareTokenService.scala"), Json("{}")),
    Row("DELETE share token", HttpMethods.DELETE, s"/api/dashboards/{id}/share-tokens/$AnyUuid", Dashboard, Set("ShareTokenService.scala"), ownerControl = false),
    // requireOwnerOnly -- pipeline permissions
    Row("GET pipeline permissions", HttpMethods.GET, "/api/pipelines/{id}/permissions", Pipeline, Set("PipelinePermissionService.scala")),
    Row("POST pipeline permissions", HttpMethods.POST, "/api/pipelines/{id}/permissions", Pipeline, Set("PipelinePermissionService.scala"),
      Json(s"""{"granteeId":"$AnyUuid","role":"viewer"}"""), ownerControl = false),
    Row("DELETE pipeline grantee permission", HttpMethods.DELETE, s"/api/pipelines/{id}/permissions/$AnyUuid", Pipeline, Set("PipelinePermissionService.scala"), ownerControl = false),
    // authorizeResourceWithSharing (public/shared dashboard read routes)
    Row("GET dashboard panels", HttpMethods.GET, "/api/dashboards/{id}/panels", Dashboard, Set("PublicDashboardRoutes.scala")),
    Row("GET panel rows", HttpMethods.GET, s"/api/dashboards/{id}/panels/$AnyUuid/rows", Dashboard, Set("PublicDashboardRoutes.scala"), ownerControl = false),
    Row("GET panel filter-capabilities", HttpMethods.GET, s"/api/dashboards/{id}/panels/$AnyUuid/filter-capabilities", Dashboard, Set("PublicDashboardRoutes.scala"), ownerControl = false),
    Row("GET panel distinct-values", HttpMethods.GET, s"/api/dashboards/{id}/panels/$AnyUuid/distinct-values?column=x", Dashboard, Set("PublicDashboardRoutes.scala"), ownerControl = false),
    Row("GET panel output-meta", HttpMethods.GET, s"/api/dashboards/{id}/panels/$AnyUuid/output-meta", Dashboard, Set("PublicDashboardRoutes.scala"), ownerControl = false),
    Row("GET panel provenance", HttpMethods.GET, s"/api/dashboards/{id}/panels/$AnyUuid/provenance", Dashboard, Set("PublicDashboardRoutes.scala"), ownerControl = false),
    // dashboard service paths (sharing-aware read first, then requireAccess for grantees)
    Row("GET dashboard panel-status", HttpMethods.GET, "/api/dashboards/{id}/panel-status", Dashboard, Set("DashboardPanelStatusRoutes.scala")),
    Row("GET dashboard export", HttpMethods.GET, "/api/dashboards/{id}/export", Dashboard, Set("DashboardService.scala")),
    Row("POST dashboard duplicate", HttpMethods.POST, "/api/dashboards/{id}/duplicate", Dashboard, Set("DashboardService.scala")),
    Row("POST dashboard layout repair", HttpMethods.POST, "/api/dashboards/{id}/layout/repair", Dashboard, Set("DashboardService.scala"),
      Json("""{"xs":[]}""")),
    Row("PATCH dashboard update", HttpMethods.PATCH, "/api/dashboards/{id}/update", Dashboard, Set("DashboardService.scala"),
      Json("""{"fields":["name"],"dashboard":{"name":"renamed"}}""")),
    Row("PATCH dashboard", HttpMethods.PATCH, "/api/dashboards/{id}", Dashboard, Set("DashboardService.scala"), Json("""{"name":"renamed"}""")),
    Row("DELETE dashboard", HttpMethods.DELETE, "/api/dashboards/{id}", Dashboard, Set("DashboardService.scala")),
    // HEL-1574: filing a dashboard in the caller's own folder needs access to it (requireAccess)
    Row("PUT dashboard folder", HttpMethods.PUT, "/api/dashboards/{id}/folder", Dashboard, Set("DashboardFolderService.scala"),
      Json("""{"folderId":null}""")),
    // HEL-2035: filing a pipeline in the caller's own folder needs access to it (requireAccess); sources and connectors
    // use an owner-scoped SQL check in ResourceFolderRepository instead (no AccessChecker call site).
    Row("PUT pipeline folder", HttpMethods.PUT, "/api/pipelines/{id}/folder", Pipeline, Set("ResourceFolderService.scala"),
      Json("""{"folderId":null}""")),
    Row("PUT dashboard contents", HttpMethods.PUT, "/api/dashboards/{id}/contents", Dashboard, Set("DashboardContentsService.scala"), Json("""{"panels":[]}""")),
    Row("POST dashboard auto-layout", HttpMethods.POST, "/api/dashboards/{id}/auto-layout", Dashboard, Set("AutoLayoutService.scala"),
      Json("""{"items":[],"cols":12}""")),
    // panel creation by dashboardId in the body (requireAccess direct)
    Row("POST panel create", HttpMethods.POST, "/api/panels", Dashboard, Set("PanelService.scala"),
      Json("""{"dashboardId":"{id}","title":"x","type":"text"}""")),
    Row("POST panel batch create", HttpMethods.POST, "/api/panels/batch", Dashboard, Set("PanelService.scala"),
      Json("""{"dashboardId":"{id}","panels":[{"title":"x","type":"text"}]}""")),
    Row("POST patch-set apply: panel create", HttpMethods.POST, "/api/patch-sets/apply", Dashboard, Set("PatchSetApplyResolvers.scala"),
      Json("""{"edits":[{"target":{"kind":"panel"},"op":"create","patch":{"dashboardId":"{id}","title":"x","type":"text"}}]}"""), patchKinds = Set("panel:create")),
    // panel-scoped (id is a PANEL id; resolved through its parent dashboard)
    Row("PATCH panel", HttpMethods.PATCH, "/api/panels/{id}", Panel, Set("PanelService.scala"), Json("""{"title":"renamed"}""")),
    Row("DELETE panel", HttpMethods.DELETE, "/api/panels/{id}", Panel, Set("PanelService.scala")),
    Row("POST panel duplicate", HttpMethods.POST, "/api/panels/{id}/duplicate", Panel, Set("PanelService.scala")),
    Row("POST panel updateBatch", HttpMethods.POST, "/api/panels/updateBatch", Panel, Set("PanelService.scala"),
      Json("""{"fields":["title"],"panels":[{"id":"{id}","title":"renamed"}]}""")),
    Row("POST panel submit", HttpMethods.POST, "/api/panels/{id}/submit", Panel, Set("PanelService.scala"), Json("""{"values":{}}"""), ownerControl = false),
    Row("GET panel form-schema", HttpMethods.GET, "/api/panels/{id}/form-schema", Panel, Set("PanelService.scala")),
    Row("POST patch-set apply: panel update", HttpMethods.POST, "/api/patch-sets/apply", Panel, Set("PatchSetApplyResolvers.scala"),
      Json("""{"edits":[{"target":{"kind":"panel","id":"{id}"},"op":"update","patch":{"title":"renamed"}}]}"""), patchKinds = Set("panel:update")),
    Row("POST patch-set apply: panel delete", HttpMethods.POST, "/api/patch-sets/apply", Panel, Set("PatchSetApplyResolvers.scala"),
      Json("""{"edits":[{"target":{"kind":"panel","id":"{id}"},"op":"delete"}]}"""), patchKinds = Set("panel:delete")),
    // pipeline steps (id is a STEP id; parent pipeline resolved through the visibility-filtered lookup)
    Row("PATCH pipeline step", HttpMethods.PATCH, "/api/pipeline-steps/{id}", Step, Set("PipelineStepWrites.scala"), Json("""{"position":0}"""), ownerControl = false),
    Row("DELETE pipeline step", HttpMethods.DELETE, "/api/pipeline-steps/{id}", Step, Set("PipelineStepWrites.scala"), ownerControl = false),
    Row("POST pipeline step duplicate", HttpMethods.POST, "/api/pipeline-steps/{id}/duplicate", Step, Set("PipelineStepWrites.scala"), ownerControl = false),
    Row("POST patch-set apply: pipelineStep update", HttpMethods.POST, "/api/patch-sets/apply", Step, Set("PatchSetApplyResolvers.scala"),
      Json("""{"edits":[{"target":{"kind":"pipelineStep","id":"{id}"},"op":"update","patch":{"position":0}}]}"""), ownerControl = false, patchKinds = Set("pipelineStep:update")),
    Row("POST patch-set apply: pipelineStep delete", HttpMethods.POST, "/api/patch-sets/apply", Step, Set("PatchSetApplyResolvers.scala"),
      Json("""{"edits":[{"target":{"kind":"pipelineStep","id":"{id}"},"op":"delete"}]}"""), ownerControl = false, patchKinds = Set("pipelineStep:delete")),
    Row("POST patch-set preview: pipelineStep update", HttpMethods.POST, "/api/patch-sets/preview", Step, Set("PatchSetApplyResolvers.scala"),
      Json("""{"edits":[{"target":{"kind":"pipelineStep","id":"{id}"},"op":"update","patch":{"position":0}}]}"""), ownerControl = false),
    Row("POST patch-set preview: pipelineStep delete", HttpMethods.POST, "/api/patch-sets/preview", Step, Set("PatchSetApplyResolvers.scala"),
      Json("""{"edits":[{"target":{"kind":"pipelineStep","id":"{id}"},"op":"delete"}]}"""), ownerControl = false),
    Row("POST patch-set apply: pipelineStep create", HttpMethods.POST, "/api/patch-sets/apply", Pipeline, Set("PatchSetApplyResolvers.scala"),
      Json("""{"edits":[{"target":{"kind":"pipelineStep","parentId":"{id}"},"op":"create","patch":{"type":"cast","config":{}}}]}"""), ownerControl = false, patchKinds = Set("pipelineStep:create")),
    // outputs (HEL-1239): id is an OUTPUT id; owner-only, single `Output not found` for foreign AND absent
    Row("POST patch-set apply: output update", HttpMethods.POST, "/api/patch-sets/apply", OutputT, Set("PatchSetOutputResolvers.scala"),
      Json("""{"edits":[{"target":{"kind":"output","id":"{id}"},"op":"update","patch":{"name":"renamed"}}]}"""), patchKinds = Set("output:update")),
    Row("POST patch-set apply: output delete", HttpMethods.POST, "/api/patch-sets/apply", OutputT, Set("PatchSetOutputResolvers.scala"),
      Json("""{"edits":[{"target":{"kind":"output","id":"{id}"},"op":"delete"}]}"""), patchKinds = Set("output:delete")),
    Row("POST patch-set preview: output update", HttpMethods.POST, "/api/patch-sets/preview", OutputT, Set("PatchSetOutputResolvers.scala"),
      Json("""{"edits":[{"target":{"kind":"output","id":"{id}"},"op":"update","patch":{"name":"renamed"}}]}"""), patchKinds = Set("output:update")),
    Row("POST patch-set preview: output delete", HttpMethods.POST, "/api/patch-sets/preview", OutputT, Set("PatchSetOutputResolvers.scala"),
      Json("""{"edits":[{"target":{"kind":"output","id":"{id}"},"op":"delete"}]}"""), patchKinds = Set("output:delete")),
    // ask (HEL-1745): the access gate runs before the model-client and tier checks, so a stranger's 404 is identical for a
    // foreign and an absent id even with no model client configured. AskPinBuilder only decides the pin of an answer a
    // caller already got; it is listed because it calls requireAccess("pipeline") (never reachable by a stranger probe).
    Row("POST dashboard ask", HttpMethods.POST, "/api/dashboards/{id}/ask", Dashboard, Set("AskAccess.scala", "AskPinBuilder.scala"), Json("""{"question":"q"}""")),
    // (The owner control is deterministic: the spec passes no model config, so an admitted ask is the 503 after the gate.)
    // HEL-2031: the panel ask; the seeded `text` panel is refused for everyone, even the owner (hence no owner control).
    // These two rows pin the non-Output refusal only; they stay green with the dashboard access check removed, so the
    // two Output-panel rows below (HEL-2052) are the ones that guard it.
    Row("POST panel ask (dashboard probed)", HttpMethods.POST, s"/api/dashboards/{id}/panels/$AnyUuid/ask", Dashboard, Set("AskAccess.scala"),
      Json("""{"question":"q"}"""), ownerControl = false),
    Row("POST panel ask (panel probed)", HttpMethods.POST, "/api/dashboards/{dash}/panels/{id}/ask", Panel, Set("AskAccess.scala"),
      Json("""{"question":"q"}"""), ownerControl = false),
    // HEL-2052: the panel is a live Output panel, so the owner is admitted (503, no model client) and only the dashboard
    // access check keeps a stranger out: remove it and the foreign arm reaches 503 while the nonexistent arm stays 404.
    Row("POST panel ask, Output panel (dashboard probed)", HttpMethods.POST, "/api/dashboards/{id}/panels/{opanel}/ask", Dashboard, Set("AskAccess.scala"),
      Json("""{"question":"q"}""")),
    Row("POST panel ask, Output panel (panel probed)", HttpMethods.POST, "/api/dashboards/{dash}/panels/{id}/ask", OutputPanelT, Set("AskAccess.scala"),
      Json("""{"question":"q"}""")),
    // HEL-1743: the seeded Output is not an insight, so even the owner gets the one 404 an unknown id gets (hence no owner control).
    Row("POST insight refresh", HttpMethods.POST, "/api/outputs/{id}/insight/refresh", OutputT, Set("InsightAccess.scala"), Json("{}"), ownerControl = false),
    Row("POST output ask", HttpMethods.POST, "/api/outputs/{id}/ask", OutputT, Set("AskAccess.scala"), Json("""{"question":"q"}""")),
    // pipeline-scoped
    Row("GET pipeline outputs", HttpMethods.GET, "/api/pipelines/{id}/outputs", Pipeline, Set("OutputService.scala")),
    Row("POST pipeline outputs", HttpMethods.POST, "/api/pipelines/{id}/outputs", Pipeline, Set("OutputService.scala"),
      Json("""{"kind":"table","name":"x","config":{}}"""), ownerControl = false),
    Row("GET pipeline", HttpMethods.GET, "/api/pipelines/{id}", Pipeline, Set("PipelineService.scala")),
    Row("PATCH pipeline", HttpMethods.PATCH, "/api/pipelines/{id}", Pipeline, Set("PipelineService.scala"), Json("""{"name":"renamed"}""")),
    Row("DELETE pipeline", HttpMethods.DELETE, "/api/pipelines/{id}", Pipeline, Set("PipelineService.scala")),
    Row("GET pipeline analyze", HttpMethods.GET, "/api/pipelines/{id}/analyze", Pipeline, Set("PipelineAnalyzeReads.scala"), ownerControl = false),
    Row("POST pipeline run", HttpMethods.POST, "/api/pipelines/{id}/run", Pipeline, Set("PipelineRunService.scala"), ownerControl = false),
    Row("GET pipeline run status", HttpMethods.GET, s"/api/pipelines/{id}/runs/$SeededRunId", Pipeline, Set("PipelineRunQueries.scala"), seedRun = true),
    Row("POST pipeline dry run", HttpMethods.POST, "/api/pipelines/{id}/run?dry=true", Pipeline, Set("PipelineRunService.scala"), ownerControl = false)
  )

  // ---- source scanning ----

  private def mainSourceRoot: Path = {
    val p = Paths.get("src/main/scala")
    require(Files.isDirectory(p), s"expected to run with cwd=backend (missing ${p.toAbsolutePath})")
    p
  }

  private def scalaFiles(): Vector[Path] = {
    val stream = Files.walk(mainSourceRoot)
    try stream.iterator().asScala.filter(_.toString.endsWith(".scala")).toVector
    finally stream.close()
  }

  /** Code lines only: drop block/line comments and doc lines so prose mentions never count. */
  private def codeLines(p: Path): Vector[String] =
    Files.readAllLines(p).asScala.toVector.map(_.trim).filterNot(l => l.startsWith("*") || l.startsWith("//") || l.startsWith("/*"))

  private val helperCall = """\b(requireOwnerOnly|requireAccess|authorizeResourceWithSharing|authorizeResource)\(""".r

  def filesCallingAccessHelpers(): Set[String] =
    scalaFiles().filter { p =>
      val name = p.getFileName.toString
      // the helpers' own definitions/implementations are not call sites
      name != "AccessCheckerImpl.scala" && name != "AccessChecker.scala" && name != "AclDirective.scala" &&
        codeLines(p).exists(l => !l.startsWith("def ") && !l.contains(" def ") && helperCall.findFirstIn(l).isDefined)
    }.map(_.getFileName.toString).toSet

  def forbiddenProducerCounts(): Map[String, Int] =
    scalaFiles().flatMap { p =>
      val n = codeLines(p).count(l => l.contains("ServiceError.Forbidden(") && !l.contains("Forbidden(_)"))
      if (n > 0) Some(p.getFileName.toString -> n) else None
    }.toMap

  private val dispatchCase = """case \("(\w+)", "(\w+)"\)""".r

  def patchSetDispatchPairs(): Set[String] = {
    val p = scalaFiles().find(_.getFileName.toString == "PatchSetApplyResolvers.scala").get
    codeLines(p).flatMap(l => dispatchCase.findFirstMatchIn(l).map(m => s"${m.group(1)}:${m.group(2)}")).toSet
  }

  /** Dispatch pairs not exercised by a table row, each with why that is sound (verified identical
   *  foreign-vs-absent by code reading + live probe in the evaluation; see forbidden-classification.md). */
  val patchKindExemptions: Map[String, String] = Map(
    "dashboard:update"  -> "sharing-aware dashboardRepo.findById(Some(user)) -> same `edit N: dashboard not found`",
    "dashboard:delete"  -> "sharing-aware dashboardRepo.findById(Some(user)) -> same message",
    "dashboard:create"  -> "no target id to probe",
    "dataSource:update" -> "owner-scoped lookup, single message",
    "dataSource:delete" -> "owner-scoped lookup, single message",
    "dataSource:create" -> "no target id to probe",
    "pipeline:update"   -> "findByIdShared(Some(user)) -> same `edit N: pipeline not found`",
    "pipeline:delete"   -> "findByIdShared(Some(user)) -> same message",
    "pipeline:create"   -> "no target id to probe",
    "output:create"     -> "rejected unsupported (400) for every caller"
  )

  /** Pinned inventory of `ServiceError.Forbidden(` producers; every entry is classified in
   *  forbidden-classification.md (all legitimate: the caller demonstrably already sees the
   *  resource, or the denial is not about a specific resource). The `PipelineRunPreview.scala` entry is
   *  the single pre-execute access re-check (`guardedExecution`, HEL-1516) that replaced the step-preview AI-closure
   *  gate (HEL-1393): reached only after `previewAtNode`'s `findByIdShared(.., Some(user))` returned the pipeline, so
   *  the caller already knew it existed; a just-revoked caller can tell 403 from 404 (HEL-1503 ruling A). */
  val expectedForbiddenProducers: Map[String, Int] = Map(
    // HEL-1858: `ApiTokenService.create`/`revoke` refuse a PAT caller (`user.tokenId` defined) before validation or any repository
    // call, so the answer names no token and cannot distinguish a real token id from an absent one; it depends only on the caller's
    // credential type, the mirror image of `McpRefreshFamilyService` below. Not an oracle. Legitimate.
    "ApiTokenService.scala"          -> 2,
    // HEL-1995: `MfaService.requireSession` refuses a PAT caller (`user.tokenId` defined) on every authenticated MFA method before any
    // repository call; the answer depends only on the credential type, never on the account's MFA state or the code supplied. Not an
    // oracle. Legitimate.
    "MfaService.scala"               -> 1,
    "AccessCheckerImpl.scala"        -> 1,
    "AutoLayoutService.scala"        -> 1,
    // HEL-2274: `ConnectorEntityService` answers a PAT's move of a credentialed Connector with 403, on `PATCH` and on the credential
    // `PUT` (one construction each). Both are reached only from a write on the row locked `FOR UPDATE` by id AND owner, after an
    // owner-scoped read, so only the Connector's own owner gets it; another user's id and an absent id are the same 404. Legitimate.
    // Pinned by `ConnectorOriginRoutesSpec` ("answer another user's Connector exactly as an absent one").
    "ConnectorEntityService.scala"   -> 2,
    // HEL-595 and HEL-2275: `SignInConnectorOps.MovedByToken`, the same 403 for a Connector that signs in at a token URL (any of its
    // addresses, by `PATCH` or rotation). Reached only after an owner-scoped read, so another user's id and an absent id are the same 404.
    "SignInConnectorOps.scala" -> 1,
    // HEL-2281: `SourceConfigEditService` answers a PAT's turning off TLS verification on a SQL source that keeps its password with
    // 403. Reached only after the owner-scoped read of the source, so only its own owner gets it; another user's id and an absent id
    // are the same 404. Legitimate. Pinned by `SqlTlsTokenEditRoutesSpec` (a stranger's edit is 404).
    "SourceConfigEditService.scala"  -> 1,
    // HEL-2279: the same refusal on the sync-settings edit. `SqlSettingsEdit.write` is reached only after that service's owner-scoped
    // read, so another user's id and an absent id are the same 404. Legitimate. Pinned by `SqlTlsTokenEditRoutesSpec`.
    "SqlSettingsEdit.scala"          -> 1,
    "DashboardContentsService.scala" -> 1,
    "DashboardService.scala"         -> 5,
    // HEL-1889: `DashboardWriteRefusal.apply` -- the in-transaction owner-or-editor re-check of a privileged panel / dashboard-contents
    // write maps a remaining VIEWER grant to the same 403 view-only answer the route's own admission gives. Reached only for a caller
    // who holds a named viewer grant (admission already showed them the dashboard); no grant, a public-only caller or a gone dashboard
    // map to the route's 404, the same as an absent resource. Reproduces an existing answer, never a new existence leak. Legitimate.
    "DashboardWriteRefusal.scala"    -> 1,
    // HEL-1630: `DraftPreviewService.authorize` -- a viewer grantee (or a just-revoked editor on the pre-walk re-check), reached only
    // after `findByIdShared(.., Some(user))` returned the pipeline, so the caller already knows it exists; an invisible pipeline is
    // the same 404 as an absent one. Legitimate.
    "DraftPreviewService.scala"      -> 1,
    // HEL-1629: `DraftSaveService.editable` -- a viewer grantee, reached only after `findByIdShared(.., Some(user))` returned the
    // pipeline, so the caller already knows it exists; an invisible pipeline is the same 404 as an absent one. Legitimate.
    "DraftSaveService.scala"         -> 1,
    "HookTriggerService.scala"       -> 1,
    // HEL-1713: `McpRefreshFamilyService.create`/`rotate` refuse a session caller (no PAT id) before any family is looked
    // up, so the answer names no resource and cannot distinguish a real family from an absent one. Not an oracle.
    "McpRefreshFamilyService.scala"  -> 2,
    // HEL-604: `WebhookIngestTokenService.create`/`revoke` refuse a PAT caller before any source is looked up (one shared value), so the
    // answer is the same for any id. The check sits on the credential type, as `ApiTokenService`'s does. Legitimate.
    "WebhookIngestTokenService.scala" -> 1,
    // HEL-2271: `WebhookSigningSecretService.set`/`revoke` refuse a PAT caller before any source is looked up (one shared value), as the
    // token service above does: the answer depends only on the caller's credential type. Legitimate.
    "WebhookSigningSecretService.scala" -> 1,
    // HEL-1743: `InsightRenderService.refresh` -- a viewer grantee refused a manual refresh, reached only after `InsightAccess.resolve`
    // (the sharing-aware `OutputRepository.findById` plus `requireAccess`) returned a grant, so the caller already knows the Output
    // exists; a stranger, an unknown id and a non-insight Output are the same 404. Legitimate. HEL-1897: the render-start
    // refusal reuses the same single `ViewerRefusal` value (still one construction site), reached only for a requester who passed admission.
    "InsightRenderService.scala"     -> 1,
    "OutputService.scala"            -> 1,
    "PanelService.scala"             -> 4,
    // HEL-1722: 5th occurrence is `PatchSetResolverSupport.prefixedWithEdit`'s `Forbidden` arm, which re-words the service's own refusal
    // (a viewer grantee of a step create/update) behind `edit N: `; it originates no new 403. The producer itself is the next entry.
    "PatchSetApplyResolvers.scala"   -> 5,
    // HEL-1492: `PipelineRunExecutor`'s NotAuthorized arm -- reached only after `submit`'s `findByIdShared(.., Some(user))`
    // + owner/editor check, so the caller already knows the pipeline exists (see the change's design.md classification).
    // HEL-1503 adds the dry-run pre-execute re-check (design.md D4), classified the same way: legitimate.
    "PipelineRunExecutor.scala"      -> 2,
    "PipelineRunPreview.scala"       -> 1,
    "PipelineRunService.scala"       -> 1,
    "PipelineService.scala"          -> 1,
    // HEL-1722: `PipelineStepWriteChecks.editorAccess`, the editor-grant rule `PipelineService.requireEditorAccess` has always applied (a viewer grantee
    // of a step create/update), now also built from the repositories alone for the patch-set resolvers. Reached only after
    // `findByIdShared(.., Some(user))` returned the pipeline, so the caller already knows it exists. Legitimate.
    "PipelineStepWriteChecks.scala"  -> 1,
    // HEL-1707: `PipelineWriteRefusal.toError` -- the in-transaction owner-or-editor re-check of a privileged pipeline write maps a
    // remaining VIEWER grant to the same 403 the route's own pre-check already gives. Reached only after that pre-check found the
    // pipeline visible to the caller, so the caller already knows it exists; no grant or a gone pipeline maps to the route's 404, the
    // same as an absent one. Reproduces an existing answer, never a new existence leak. Legitimate.
    "PipelineWriteRefusal.scala"     -> 1
  )
}
