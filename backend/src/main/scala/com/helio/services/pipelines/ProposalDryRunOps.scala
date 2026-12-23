package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, PipelineProposal, PipelineProposalSource, ProposalRestApiConfig}
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, DataSourceKind, OutputId}

import scala.concurrent.Future

private[pipelines] trait ProposalDryRunOps { this: PipelineProposalService =>

  import PipelineProposalService._

  /** HEL-1638: apply's pre-write checks as a dry run (writes nothing): `PipelineCreateDryRun` (preflight, ownership, Output
   *  `fieldMapping` column-at-node) through the same functions `createTransactional` calls, with each root's schema as apply
   *  would persist it. Run by `validate` and, before any write, by `apply`. Inline static/sql/rest roots are dry-run through
   *  [[PipelineRootDryRun]]; the live fetch of a rest/sql root is charged to the source-fetch budget when `chargeFetches`
   *  (validate) and not on apply, whose preceding propose already paid and whose `createRest`/`createSql` make the one
   *  persisted-path fetch.
   *
   *  HEL-1727 order: the request-only preflight and cross-owner checks run BEFORE any root's schema fetch, so a proposal with a
   *  step problem is refused without spending a source-fetch unit on each retry (the patch-set resolver has the same order).
   *  Only the Output `fieldMapping` column check needs the fetched schema, so it stays after the roots. With several inline
   *  roots the fold is serial: root 0's charged fetch still precedes root 1's schema-free inline create checks. A step problem
   *  is reported before a root problem; apply runs this same function, so propose and apply agree. */
  private[pipelines] def dryRun(proposal: PipelineProposal, user: AuthenticatedUser, unit: SchemaUnit, chargeFetches: Boolean): Future[Either[ServiceError, Unit]] = {
    val req = CreatePipelineRequest(
      name    = proposal.pipelineName.trim,
      roots   = proposal.roots.map(r => CreatePipelineRootRequest(sourceId = Some("dry-run"), clientId = r.clientId)),
      tag     = None,
      steps   = proposal.steps,
      outputs = proposal.outputs
    )
    createDryRun.preflight(req, user).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(indices) =>
        proposal.roots.zipWithIndex.foldLeft(Future.successful[Either[ServiceError, Vector[DryRunRoot]]](Right(Vector.empty))) {
          case (acc, (root, idx)) =>
            acc.flatMap {
              case Left(err)   => Future.successful(Left(err))
              case Right(done) => dryRunRootSchema(root, idx, user, unit, chargeFetches).map(_.map(done :+ _))
            }
        }.flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(roots) =>
            indices match {
              case None => Future.successful(Right(()))
              case Some(idxs) =>
                createDryRun.checkOutputs(req, idxs, roots.map(_.schema), roots.zipWithIndex.collect { case (r, i) if r.fetchError.isDefined => i -> r.fetchError.get }.toMap, user)
            }
        }
    }
  }

  private def dryRunRootSchema(source: PipelineProposalSource, idx: Int, user: AuthenticatedUser, unit: SchemaUnit, chargeFetches: Boolean): Future[Either[ServiceError, DryRunRoot]] = {
    val address = PipelineService.rootAddress(idx)
    val name    = inlineName(source)
    def missingConfig = PipelineRootDryRun.Spec.Invalid(ServiceError.BadRequest(s"$address.config is required for an inline source"))
    val spec: PipelineRootDryRun.Spec = (source.sourceId, source.`type`.map(DataSourceKind.canonicalize)) match {
      case (Some(sourceId), _)                  => PipelineRootDryRun.Spec.Existing(sourceId)
      case (None, Some(DataSourceKind.Csv))     => PipelineRootDryRun.Spec.Csv
      case (None, Some(DataSourceKind.Dataset)) => source.staticConfig.fold(missingConfig: PipelineRootDryRun.Spec)(PipelineRootDryRun.Spec.Static(name, _))
      case (None, Some(DataSourceKind.Sql))     => source.sqlConfig.fold(missingConfig: PipelineRootDryRun.Spec)(PipelineRootDryRun.Spec.Sql(name, _))
      case (None, Some(DataSourceKind.RestApi)) => source.restConfig.fold(missingConfig: PipelineRootDryRun.Spec)(c => PipelineRootDryRun.Spec.Rest(name, ProposalRestApiConfig.toRestApiConfigPayload(c)))
      case _                                    => PipelineRootDryRun.Spec.Invalid(ServiceError.BadRequest(s"$address: sourceId or inline type is required"))
    }
    rootDryRun.rootSchema(spec, address, user, unit, chargeFetches, s"$address: data source not found", inlineCsvRejection(address))
  }

  private[pipelines] def inlineCsvRejection(address: String): ServiceError =
    ServiceError.UnprocessableEntity(
      s"$address: inline csv sources are not supported by apply-proposal yet; create the CSV source separately and reference it via sourceId"
    )

  /** HEL-914 task 6b.4: ownership-checks EVERY root, not only the first — a
   *  serial fold so the FIRST unreadable root's address is what's reported
   *  (matches `resolveAllRoots`'s own left-to-right, first-failure order). */
  private[pipelines] def validateAllSourceReferences(roots: Vector[PipelineProposalSource], user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    roots.zipWithIndex.foldLeft(Future.successful[Either[ServiceError, Unit]](Right(()))) {
      case (acc, (root, idx)) =>
        acc.flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(_)  => validateSourceReference(root, idx, user)
        }
    }

  private def validateSourceReference(source: PipelineProposalSource, idx: Int, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    source.sourceId match {
      case None => Future.successful(Right(()))
      case Some(sourceId) =>
        dataSourceRepo.findByIdOwned(DataSourceId(sourceId), user).flatMap {
          case Some(_) => Future.successful(Right(()))
          case None =>
            // HEL-1639 D4: the commonest mistake is an Output id in `sourceId`. Name it, and name the pipeline to extend, but
            // only when the caller can read that Output (owner or pipeline grantee): a stranger's Output id is just an
            // unknown source, so nothing leaks across tenants.
            OutputReadAccess.readablePipelineId(outputRepo, pipelineService, OutputId(sourceId), user).map {
              case Some(pipelineId) =>
                Left(ServiceError.BadRequest(
                  s"${PipelineService.rootAddress(idx)}: '$sourceId' is an Output, not a data source. Outputs cannot be pipeline roots; " +
                    s"add steps or Outputs to its pipeline $pipelineId with propose_patch_set"
                ))
              case None => Left(ServiceError.NotFound(s"${PipelineService.rootAddress(idx)}: data source not found"))
            }
        }
    }
}
