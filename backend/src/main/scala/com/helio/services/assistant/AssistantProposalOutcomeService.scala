package com.helio.services.assistant

import com.helio.api.protocols.assistant.{AssistantProposalOutcomeProtocol, ProposalOutcomeLink, ProposalOutcomeResponse}
import com.helio.api.protocols.patchsets.{PatchSet, PatchSetApplyResponse}
import com.helio.api.protocols.pipelines.PipelineProposal
import com.helio.api.protocols.proposals.{CombinedProposal, DashboardProposal}
import com.helio.domain.connectors.{SchemaUnit, SchemaUnits}
import com.helio.domain.model.{AssistantConversationId, AuthenticatedUser, StoredJson}
import com.helio.domain.util.{Clock, SystemClock}
import com.helio.infrastructure.ai.ClaudeToolMessage
import com.helio.infrastructure.persistence.assistant.AssistantConversationRepository._
import com.helio.infrastructure.persistence.assistant.{AssistantProposalOutcomeRepository, AssistantProposalOutcomeRow}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import com.helio.services.ServiceError
import com.helio.services.pipelines.PipelineProposalService
import com.helio.services.patchsets.PatchSetApplyService
import com.helio.services.proposals.{CombinedProposalService, DashboardProposalService}
import org.slf4j.LoggerFactory
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration._
import scala.util.{Failure, Success, Try}
import scala.util.control.NonFatal

/** What `apply` and `reject` answer; the route maps each to its status. */
sealed trait ProposalApplyResult
object ProposalApplyResult {
  /** `200`: the outcome as recorded now (applied, rejected, or a failed apply: a failure is a recorded outcome). */
  final case class Recorded(outcome: ProposalOutcomeResponse) extends ProposalApplyResult
  /** `409`: a decision (or an apply in flight) already exists; nothing was applied or changed. */
  final case class Decided(outcome: ProposalOutcomeResponse) extends ProposalApplyResult
  /** `409 PROPOSAL_REPLACED`: a later proposal supersedes this one; nothing was recorded or applied. */
  case object Replaced extends ProposalApplyResult
  /** 400/404, or the patch set's `409 PATCH_SET_STALE`: nothing was recorded or applied. */
  final case class Refused(error: ServiceError) extends ProposalApplyResult
}

/** HEL-2043: applies or rejects an assistant proposal and records the outcome exactly once.
 *
 *  Apply is claim, apply, finalize (D2): the outcome row's primary key plus a conditional update is the exactly-once guard, so a
 *  double click, two tabs and a retry after a refresh never run two applies. A refusal BEFORE any write (`prewrite`) records a
 *  retryable failure; anything after the first write is terminal, because the services are not transactional and a retry could
 *  create things twice (D2a). The transcript is user-writable, so a proposal found in it confers no privilege: every apply runs
 *  the same validation as the kind's own route. */
final class AssistantProposalOutcomeService(
    conversations: AssistantConversationService,
    repo: AssistantProposalOutcomeRepository,
    dashboards: DashboardProposalService,
    pipelines: PipelineProposalService,
    combined: CombinedProposalService,
    patchSets: PatchSetApplyService,
    names: LinkNames,
    clock: Clock = SystemClock,
    hooks: ProposalApplyHooks = ProposalApplyHooks.None,
    // HEL-2215 D3a row 15: the apply's work-scoped schema unit (production: the shared rows pool); a spec injects its own.
    schemaUnits: SchemaUnits = SchemaUnits.production
)(implicit ec: ExecutionContext) {

  import AssistantProposalOutcomeService._
  import ProposalApplyResult._

  private val log = LoggerFactory.getLogger(getClass)

  /** Every outcome of the conversation, `applying` rows past [[ApplyStaleAfter]] read as `interrupted`. */
  def outcomes(user: AuthenticatedUser, conversationId: String): Future[Vector[ProposalOutcomeResponse]] =
    repo.list(user.id.value, conversationId).map(_.map(view))

  def apply(user: AuthenticatedUser, id: AssistantConversationId, toolUseId: String, body: JsValue): Future[ProposalApplyResult] =
    schemaUnits.scoped(user.id.value) { unit =>
      withProposal(user, id, toolUseId) { (proposal, replaced) =>
        decode(proposal, body) match {
          case Left(err)                  => Future.successful(Refused(err))
          case Right(_) if replaced       => Future.successful(Replaced)
          case Right(decoded)             =>
            repo.find(user.id.value, id.value, toolUseId).flatMap {
              case Some(row) if !(row.status == "failed" && row.retryable) => Future.successful(Decided(view(row)))
              case _ =>
                preClaimCheck(decoded, user, unit).flatMap {
                  case Some(stale) => Future.successful(Refused(stale))
                  case None        => claimAndApply(user, id, proposal, decoded, unit)
                }
            }
        }
      }
    }

  def reject(user: AuthenticatedUser, id: AssistantConversationId, toolUseId: String): Future[ProposalApplyResult] =
    withProposal(user, id, toolUseId) { (proposal, replaced) =>
      if (replaced) Future.successful(Replaced)
      else
        repo.reject(user.id.value, id.value, toolUseId, proposal.kind).flatMap { rejected =>
          repo.find(user.id.value, id.value, toolUseId).map {
            case Some(row) => if (rejected) Recorded(view(row)) else Decided(view(row))
            case None      => Refused(ServiceError.NotFound("Proposal not found"))
          }
        }
    }

  private def withProposal(user: AuthenticatedUser, id: AssistantConversationId, toolUseId: String)(
      f: (AssistantProposalTranscript.Proposal, Boolean) => Future[ProposalApplyResult]
  ): Future[ProposalApplyResult] =
    conversations.get(user, id).flatMap {
      case Left(err) => Future.successful(Refused(err))
      case Right(detail) =>
        AssistantProposalTranscript.find(detail.transcript.convertTo[Seq[ClaudeToolMessage]], toolUseId) match {
          case None                      => Future.successful(Refused(ServiceError.NotFound("Proposal not found")))
          case Some((proposal, replaced)) => f(proposal, replaced)
        }
    }

  /** The read-only patch-set stale check, before the claim (design D2a): only a stale answer is returned; a resolve or UUID
   *  refusal falls through to the claim, where the apply reproduces it and records a retryable failure. */
  private def preClaimCheck(decoded: Decoded, user: AuthenticatedUser, unit: SchemaUnit): Future[Option[ServiceError]] =
    decoded match {
      case Decoded.Patch(ps) =>
        patchSets.checkStale(ps, user, unit).map {
          case Left(stale: ServiceError.PatchSetStale) => Some(stale)
          case _                                       => None
        }
      case _ => Future.successful(None)
    }

  private def claimAndApply(user: AuthenticatedUser, id: AssistantConversationId, proposal: AssistantProposalTranscript.Proposal, decoded: Decoded, unit: SchemaUnit): Future[ProposalApplyResult] =
    hooks.beforeClaim(proposal.kind).flatMap(_ => repo.claim(user.id.value, id.value, proposal.toolUseId, proposal.kind)).flatMap {
      case false =>
        repo.find(user.id.value, id.value, proposal.toolUseId).map {
          case Some(row) => Decided(view(row))
          case None      => Refused(ServiceError.NotFound("Proposal not found"))
        }
      case true =>
        runApply(user, proposal, decoded, unit).transformWith(settled => finalizeOutcome(user, id, proposal, settled))
    }

  private def runApply(user: AuthenticatedUser, proposal: AssistantProposalTranscript.Proposal, decoded: Decoded, unit: SchemaUnit): Future[Result] =
    hooks.beforeWrite(proposal.kind).flatMap { _ =>
      decoded match {
        case Decoded.Dashboard(p) =>
          guarded(dashboards.prewrite(p, user), dashboards.write(p, user)) { case (d, _) =>
            Future.successful(Done(ProposalLinks(Vector(ProposalOutcomeLink("dashboard", d.id.value, d.name)), Vector.empty), None))
          }
        case Decoded.Pipeline(p) =>
          guarded(pipelines.prewrite(p, user, unit), pipelines.write(p, user, unit)) { r =>
            Future.successful(Done(ProposalLinks(Vector(ProposalOutcomeLink("pipeline", r.pipeline.id, r.pipeline.name)), Vector.empty), None))
          }
        case Decoded.Combined(p) =>
          guarded(combined.prewrite(p, user, unit), combined.write(p, user, unit)) { r =>
            Future.successful(Done(ProposalLinks(Vector(
              ProposalOutcomeLink("pipeline", r.pipeline.pipeline.id, r.pipeline.pipeline.name),
              ProposalOutcomeLink("dashboard", r.dashboard.dashboard.id, r.dashboard.dashboard.name)
            ), Vector.empty), None))
          }
        case Decoded.Patch(ps) => applyPatch(user, proposal, ps, unit)
      }
    }

  /** `prewrite` writes nothing, so any refusal from it is retryable; anything `write` returns or throws came after a write. */
  private def guarded[A](prewrite: Future[Either[ServiceError, Unit]], write: => Future[Either[ServiceError, A]])(done: A => Future[Done]): Future[Result] =
    prewrite.flatMap {
      case Left(err) => Future.successful(Failed(err.message, retryable = true))
      case Right(_) =>
        write.flatMap {
          case Left(err) => Future.successful(Failed(err.message + PartlyApplied, retryable = false))
          case Right(a)  => done(a)
        }
    }

  private def applyPatch(user: AuthenticatedUser, proposal: AssistantProposalTranscript.Proposal, ps: PatchSet, unit: SchemaUnit): Future[Result] = {
    // the server REPLACES any body proposalId with the one it minted (when that is a UUID): the body is the client's copy
    val minted = Try(StoredJson.parse(proposal.resultContent).asJsObject.fields.get("proposalId")).toOption.flatten
      .collect { case JsString(s) if Try(UUID.fromString(s)).isSuccess => s }
    patchSets.apply(ps.copy(proposalId = minted), user, unit).flatMap {
      case Left(err: ServiceError.PatchSetAlreadyApplied) => Future.successful(Failed(err.message, retryable = false))
      case Left(err)                                       => Future.successful(Failed(err.message, retryable = true))
      case Right(resp) if resp.failure.isEmpty =>
        AssistantProposalLinks.forPatch(ps, resp, names).map(links => Done(links, resp.applicationId))
      case Right(resp: PatchSetApplyResponse) =>
        val clean = resp.edits.forall(_.status == "rolledBack")
        val msg   = resp.failure.getOrElse("The changes could not be applied.")
        Future.successful(Failed(if (clean) msg else msg + PartlyApplied, retryable = clean))
    }
  }

  private def finalizeOutcome(
      user: AuthenticatedUser,
      id: AssistantConversationId,
      proposal: AssistantProposalTranscript.Proposal,
      settled: Try[Result]
  ): Future[ProposalApplyResult] = {
    val owner = user.id.value
    val write: Future[Boolean] = settled match {
      case Success(Done(links, applicationId)) =>
        repo.finalizeApplied(owner, id.value, proposal.toolUseId, links.links.toJson.compactPrint, links.notes.toJson.compactPrint, applicationId)
      case Success(Failed(reason, retryable)) =>
        repo.finalizeFailed(owner, id.value, proposal.toolUseId, reason, retryable)
      case Failure(ex) =>
        log.warn(s"Assistant proposal apply failed for conversation ${id.value}, tool use ${proposal.toolUseId}", ex)
        repo.finalizeFailed(owner, id.value, proposal.toolUseId, "The apply failed unexpectedly." + PartlyApplied, retryable = false)
    }
    write.transformWith { written =>
      written.failed.foreach(ex => log.warn(s"Could not record the outcome of conversation ${id.value}, tool use ${proposal.toolUseId} after the apply finished", ex))
      repo.find(owner, id.value, proposal.toolUseId).map {
        case Some(row) => Recorded(view(row))
        case None      => Refused(ServiceError.NotFound("Proposal not found"))
      }.recover { case NonFatal(_) => Refused(ServiceError.InternalError("The outcome could not be read after the apply")) }
    }
  }

  /** The stored row as the API shows it: an `applying` row past [[ApplyStaleAfter]] is `interrupted` (derived, never stored). */
  private def view(row: AssistantProposalOutcomeRow): ProposalOutcomeResponse = {
    val interrupted = row.status == "applying" && row.updatedAt.isBefore(Instant.ofEpochMilli(clock.now().toEpochMilli - ApplyStaleAfter.toMillis))
    ProposalOutcomeResponse(
      toolUseId     = row.toolUseId,
      kind          = row.kind,
      status        = if (interrupted) "interrupted" else row.status,
      retryable     = row.retryable,
      reason        = if (interrupted) Some(InterruptedReason) else row.reason,
      links         = Try(StoredJson.parse(row.links).convertTo[Vector[ProposalOutcomeLink]]).getOrElse(Vector.empty),
      notes         = Try(StoredJson.parse(row.notes).convertTo[Vector[String]]).getOrElse(Vector.empty),
      applicationId = row.applicationId,
      updatedAt     = row.updatedAt.toString
    )
  }
}

object AssistantProposalOutcomeService extends AssistantProposalOutcomeProtocol {

  /** The routes tree's wiring: the SAME proposal services and patch-set applier the kinds' own routes use, link names read from the
   *  same repositories, the system clock. */
  def wired(
      conversations: AssistantConversationService,
      repo: AssistantProposalOutcomeRepository,
      dashboards: DashboardProposalService,
      pipelines: PipelineProposalService,
      combined: CombinedProposalService,
      patchSets: PatchSetApplyService,
      dashboardRepo: DashboardRepository,
      pipelineRepo: PipelineRepository,
      hooks: ProposalApplyHooks,
      schemaUnits: SchemaUnits = SchemaUnits.production
  )(implicit ec: ExecutionContext): AssistantProposalOutcomeService =
    new AssistantProposalOutcomeService(
      conversations, repo, dashboards, pipelines, combined, patchSets,
      LinkNames.fromRepositories(dashboardRepo, pipelineRepo), SystemClock, hooks, schemaUnits
    )

  /** An `applying` outcome older than this reads as `interrupted`: three times the pipeline-run stale window, well past any apply. */
  val ApplyStaleAfter: FiniteDuration = 30.minutes

  val InterruptedReason = "The apply did not finish in time. Check your dashboards and pipelines before asking for a new proposal."
  private val PartlyApplied = " It may have partly applied: check your dashboards and pipelines before asking for a new proposal."

  private sealed trait Result
  private final case class Done(links: ProposalLinks, applicationId: Option[String]) extends Result
  private final case class Failed(reason: String, retryable: Boolean) extends Result

  /** The request body, decoded for the proposal's kind. */
  private sealed trait Decoded
  private object Decoded {
    final case class Dashboard(p: DashboardProposal) extends Decoded
    final case class Pipeline(p: PipelineProposal)   extends Decoded
    final case class Combined(p: CombinedProposal)   extends Decoded
    final case class Patch(p: PatchSet)              extends Decoded
  }

  private def decode(proposal: AssistantProposalTranscript.Proposal, body: JsValue): Either[ServiceError, Decoded] = {
    import AssistantProposalBodyJson._
    def field(key: String): Either[ServiceError, JsValue] =
      body match {
        case o: JsObject if o.fields.contains(key) => Right(o.fields(key))
        case _                                     => Left(ServiceError.BadRequest(s"The request body needs a `$key` for a ${proposal.kind} proposal"))
      }
    def read[A](key: String)(f: JsValue => A): Either[ServiceError, A] =
      field(key).flatMap(v => Try(f(v)).toEither.left.map(_ => ServiceError.BadRequest(s"The `$key` in the request body could not be read")))
    proposal.kind match {
      case "dashboard" => read("proposal")(_.convertTo[DashboardProposal]).map(Decoded.Dashboard.apply)
      case "pipeline"  => read("proposal")(_.convertTo[PipelineProposal]).map(Decoded.Pipeline.apply)
      case "combined"  => read("proposal")(_.convertTo[CombinedProposal]).map(Decoded.Combined.apply)
      case _           => read("patchSet")(_.convertTo[PatchSet]).map(Decoded.Patch.apply)
    }
  }
}
