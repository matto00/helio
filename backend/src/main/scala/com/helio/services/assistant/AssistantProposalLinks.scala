package com.helio.services.assistant

import com.helio.api.protocols.assistant.ProposalOutcomeLink
import com.helio.api.protocols.patchsets.{Edit, EditOutcome, PatchSet, PatchSetApplyResponse}
import com.helio.domain.model.{DashboardId, PipelineId}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import spray.json._

import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try
import scala.util.control.NonFatal

/** What an applied proposal changed, as links to pages (`dashboard`, `pipeline`, `dataSource`) plus notes for changes that have no
 *  page (a deletion). HEL-2043 D4, one rule per kind of edit. An edit that did not apply contributes nothing; links are
 *  deduplicated in edit order. Names are captured when the outcome is recorded: from the edit's own state when it carries one,
 *  else read through [[LinkNames]]. */
final case class ProposalLinks(links: Vector[ProposalOutcomeLink], notes: Vector[String])

object ProposalLinks {
  val Empty: ProposalLinks = ProposalLinks(Vector.empty, Vector.empty)
}

/** How a link to a dashboard or pipeline that the edit did not name finds its name (the stored name, `None` when gone). */
final case class LinkNames(dashboard: String => Future[Option[String]], pipeline: String => Future[Option[String]])

object LinkNames {

  /** The lookups the routes tree wires: the stored name from the same repositories the kinds' own routes use. */
  def fromRepositories(dashboards: DashboardRepository, pipelines: PipelineRepository)(implicit
      ec: ExecutionContext
  ): LinkNames =
    LinkNames(
      id => dashboards.findByIdInternal(DashboardId(id)).map(_.map(_.name)),
      id => pipelines.findByIdInternal(PipelineId(id)).map(_.map(_.name))
    )
}

private[assistant] object AssistantProposalLinks {

  /** The page-less kind of thing an edit deleted, for the note. */
  private val DeleteNoteNouns = Map("dashboard" -> "dashboard", "pipeline" -> "pipeline", "dataSource" -> "data source")

  /** The label a link gets when its stored name could not be read. */
  private val GenericLabels = Map("dashboard" -> "Dashboard", "pipeline" -> "Pipeline", "dataSource" -> "Data source")

  def forPatch(patchSet: PatchSet, response: PatchSetApplyResponse, names: LinkNames)(implicit ec: ExecutionContext): Future[ProposalLinks] = {
    val applied = response.edits.filter(_.status == "applied")
    Future.traverse(applied) { outcome =>
      patchSet.edits.lift(outcome.index).fold[Future[ProposalLinks]](Future.successful(ProposalLinks.Empty))(edit => forEdit(edit, outcome, names))
    }.map { parts =>
      val links = parts.flatMap(_.links).foldLeft(Vector.empty[ProposalOutcomeLink])((acc, l) => if (acc.exists(a => a.kind == l.kind && a.id == l.id)) acc else acc :+ l)
      ProposalLinks(links, parts.flatMap(_.notes).distinct)
    }
  }

  private def field(json: Option[JsValue], key: String): Option[String] =
    json.collect { case o: JsObject => o }.flatMap(_.fields.get(key)).collect { case JsString(s) if s.nonEmpty => s }

  private def forEdit(edit: Edit, outcome: EditOutcome, names: LinkNames)(implicit ec: ExecutionContext): Future[ProposalLinks] = {
    val op      = edit.op
    val target  = edit.target
    val created = outcome.newId
    val name    = field(outcome.resultingState, "name").orElse(field(outcome.priorState, "name"))
    // The edits ALREADY applied, so a name that cannot be read (the lookup throws or its Future fails) must not turn the outcome
    // into a failure: the link keeps its id and gets a generic label (a name that is simply gone stays empty, as before).
    def named(kind: String, i: String, lookup: String => Future[Option[String]]): Future[String] =
      Future.fromTry(Try(lookup(i))).flatten.map(_.getOrElse("")).recover { case NonFatal(_) => GenericLabels.getOrElse(kind, "") }
    def one(kind: String, id: Option[String], known: Option[String], lookup: String => Future[Option[String]]): Future[ProposalLinks] =
      id.fold[Future[ProposalLinks]](Future.successful(ProposalLinks.Empty)) { i =>
        known.fold(named(kind, i, lookup))(n => Future.successful(n)).map(n => ProposalLinks(Vector(ProposalOutcomeLink(kind, i, n)), Vector.empty))
      }
    def noteOf(kind: String): Future[ProposalLinks] =
      Future.successful(ProposalLinks(Vector.empty, Vector(s"Deleted ${DeleteNoteNouns(kind)} ${name.getOrElse("")}".trim)))
    def dashboardOf(id: Option[String]) = one("dashboard", id, None, names.dashboard)
    def pipelineOf(id: Option[String])  = one("pipeline", id, None, names.pipeline)

    (target.kind, op) match {
      case ("panel", "create")                      => dashboardOf(field(edit.createPatch, "dashboardId"))
      case ("panel", _)                             => dashboardOf(field(outcome.priorState, "dashboardId"))
      case ("dashboard", "create")                  => one("dashboard", created, name, names.dashboard)
      case ("dashboard", "delete")                  => noteOf("dashboard")
      case ("dashboard", _)                         => one("dashboard", target.id, name, names.dashboard)
      case ("pipeline", "create")                   => one("pipeline", created, name, names.pipeline)
      case ("pipeline", "delete")                   => noteOf("pipeline")
      case ("pipeline", _)                          => one("pipeline", target.id, name, names.pipeline)
      case ("pipelineStep" | "output", "create")    => pipelineOf(target.parentId.orElse(field(edit.createPatch, "pipelineId")))
      // a step delete's prior state wraps the step (`{"step": {...}, "boundOutputs": [...]}`), so its pipeline id sits one level down
      case ("pipelineStep" | "output", _)           =>
        pipelineOf(field(outcome.priorState, "pipelineId").orElse(field(outcome.priorState.collect { case o: JsObject => o }.flatMap(_.fields.get("step")), "pipelineId")))
      case ("dataSource", "delete")                 => noteOf("dataSource")
      case ("dataSource", "create")                 => one("dataSource", created, name, _ => Future.successful(None))
      case ("dataSource", _)                        => one("dataSource", target.id, name, _ => Future.successful(None))
      case _                                        => Future.successful(ProposalLinks.Empty)
    }
  }
}
