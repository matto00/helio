package com.helio.services.pipelines

import com.helio.services.{ServiceError, SourceReadRefusal}
import com.helio.services.sources.{ContentSourceSupport, RestEphemeral, SourceService, StoredSchemaLists, StoredSchemaLookup, StoredSchemaRef}
import com.helio.api.protocols.pipelines.{CreatePipelineTransactionalStepRequest, PipelineProposal, PipelineProposalSource, ProposalRestApiConfig}
import com.helio.api.protocols.sources.{RestApiConfigPayload, SqlSourceConfigPayload}
import com.helio.domain.model.{AuthenticatedUser, DataFieldType, DataSourceId, DataSourceKind, InferredSchema, PipelineStepKind, RestApiConfig}
import com.helio.domain.engine.{AnalyzeSchemaWarnings, PipelineAnalyzeService, ProjectionRefused, SchemaField}
import com.helio.domain.connectors.{ConnectorResolveContext, ReadOnlySqlGuard, RestApiConnectorDriver, SchemaUnit, SqlConnectorDriver, SqlRowsClaim}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import spray.json._

import java.net.InetAddress
import scala.concurrent.{ExecutionContext, Future}

/** Dry-analyze of a not-yet-created `PipelineProposal` (`analyzeProposal`) and its source resolution. Split out of `PipelineService` (HEL-1463). */
private[pipelines] final class PipelineProposalAnalyze(
    dataSourceRepo: DataSourceRepository,
    connector: RestApiConnectorDriver,
    sourceService: SourceService,
    support: PipelineServiceSupport
)(implicit ec: ExecutionContext) {

  import support.{toWarningResponse, toAnalyzeStepResponse}

  private val storedLists    = new StoredSchemaLists(dataSourceRepo)
  private val outputAnalyses = new ProposalOutputAnalyses(support)

  /** A proposed root as the fold resolved it: an existing source's list is read later, with the step's other lists, in one claim (HEL-2239 D4). */
  private case class PendingRoot(name: String, columns: Either[DataSourceId, Vector[SchemaField]])

  /** Dry-analyze a not-yet-created `PipelineProposal` (HEL-381): resolve/derive the
   *  source schema, fold the proposed steps through the same `PipelineAnalyzeService`
   *  engine the full analyze uses, and return the projected schema — no persistence,
   *  no run (design.md D1).
   *
   *  Validates every step's `type` against `PipelineStepKind.All` *before* resolving
   *  the source or building `stepInputs` — mirroring `PipelineStepCreate.addStepReporting`'s existing guard
   *  — and short-circuits with `ServiceError.BadRequest` for an unrecognized kind.
   *  Unlike an in-schema-range "bad config" (surfaced as a per-step `validationError`
   *  in a `200`, see `toAnalyzeStepResponse`'s tolerant decode), an unrecognized `type`
   *  has no corresponding `AnalyzeStepResponse` subtype to construct at all — the
   *  response union is closed over registered kinds — so a hard `400` for the whole
   *  proposal (not a per-step field) is the only representable outcome. Without this
   *  guard, an unregistered `type` would flow through `PipelineAnalyzeService.analyze`
   *  harmlessly (it degrades to a per-step "Unknown op" validationError there) only to
   *  then throw inside `toAnalyzeStepResponse`'s `PipelineStepConfigCodec.decode`
   *  re-decode — an uncaught `IllegalStateException` surfacing as an unhandled `500`,
   *  since `schemas/pipelines/pipeline-proposal.schema.json` deliberately leaves step `type`
   *  unconstrained (checked at apply time, not by this schema) and no
   *  `ExceptionHandler` is registered anywhere in the backend.
   *
   *  HEL-914 task 3.6/D4: projects PER NODE across lanes, reusing the same `analyzeNodes`
   *  multi-root/lane projection the persisted-pipeline route uses — never a
   *  second, un-applied-proposal-specific projection. Each proposed root gets a stable key
   *  (its own `clientId` when given, else its request index as a string) so a step's
   *  `rootClientId` (or, for a single-root proposal, the implicit root) resolves against the
   *  right root's schema, and a rejoin node's schema derives from BOTH incoming lanes. */
  def analyzeProposal(proposal: PipelineProposal, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, ProposalAnalysis]] =
    // HEL-2221: this route never runs `validateStructure`, so the client-id check runs here, before any map or set keyed by them.
    ProposalClientIds.checkAnalyze(proposal).flatMap(_ => validateStepKinds(proposal.steps)) match {
      case Left(err) => Future.successful(Left(err))
      case Right(_) =>
        resolveAllProposalRoots(proposal, user, unit).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(roots) =>
            val secondaryIds = PipelineStepOwnership.secondarySourceIds(proposal.steps.map(r => r.`type` -> r.config.compactPrint))
            // HEL-1236: caller-scoped -- an un-applied proposal's join secondary has not passed `validateStepCrossOwnerRefs`, so it
            // must never resolve another tenant's schema.
            val refs = roots.zipWithIndex.collect { case (PendingRoot(_, Left(id)), idx) =>
              StoredSchemaRef(id, SchemaScope.Owned(user), Some(rootNotFound(idx, id.value)))
            } ++ secondaryIds.map(StoredSchemaRef(_, SchemaScope.Owned(user)))

            UpsertTargetAnalysis.problems(proposal.steps.map(r => (r.clientId, r.`type`, r.config.compactPrint)), user, dataSourceRepo).flatMap { upsertProblems =>
              storedLists.heldBy(refs, unit).map(_.flatMap(project(proposal, user, unit, roots, secondaryIds, upsertProblems, _)))
            }.recover { case refused: ProjectionRefused => Left(SourceReadRefusal.connectorFailure(refused.message)) }
        }
    }

  private def project(
      proposal: PipelineProposal,
      user: AuthenticatedUser,
      unit: SchemaUnit,
      roots: Vector[PendingRoot],
      secondaryIds: Vector[DataSourceId],
      upsertProblems: Map[String, String],
      lookup: StoredSchemaLookup
  ): Either[ServiceError, ProposalAnalysis] = {
    val scope    = SchemaScope.Owned(user)
    val rootKeys = proposal.roots.zipWithIndex.map { case (root, idx) => root.clientId.getOrElse(idx.toString) }
    val schemas  = roots.map(r => r.columns.fold(id => lookup.get(id, scope).getOrElse(Vector.empty[SchemaField]), identity))
    val schemasByRoot: Map[String, Vector[SchemaField]] = rootKeys.zip(schemas).toMap
    val secondarySchemas = secondaryIds.flatMap(id => lookup.get(id, scope).filter(_.nonEmpty).map(id.value -> _)).toMap
    val defaultRootKey   = rootKeys.head

    // HEL-412 (design.md Decision 3, boundary iv): a proposal step
    // carrying `enabled: false` is treated as absent, matching what
    // the live analyze endpoint would report once applied.
    val nodeInputs = proposal.steps.zipWithIndex.map { case (req, i) =>
      PipelineAnalyzeService.NodeStepInput(
        id           = req.clientId,
        parentStepId = req.parentStepId,
        position     = i,
        op           = req.`type`,
        config       = req.config.compactPrint,
        rootId       = Some(req.rootClientId.filter(_.trim.nonEmpty).getOrElse(defaultRootKey)),
        enabled      = req.enabled.getOrElse(true)
      )
    }
    // An existing root's list is charged by the read; an inline one by its inference.
    val meter = new DerivedColumnCharges(unit)
    meter.alreadyCharged(lookup.all)
    meter.alreadyCharged(schemas)
    val projections  = UpsertTargetAnalysis.overlay(PipelineAnalyzeService.analyzeNodes(nodeInputs, schemasByRoot, secondarySchemas, meter), upsertProblems)
    val enabledSteps = proposal.steps.filter(_.enabled.getOrElse(true))
    val analyzed     = enabledSteps.flatMap(s => projections.get(s.clientId))
    val warnings     = AnalyzeSchemaWarnings.compute(nodeInputs, projections, secondarySchemas).map(toWarningResponse)

    outputAnalyses(proposal.outputs, proposal.steps, rootKeys, schemasByRoot, projections).map { outputs =>
      ProposalAnalysis(
        roots    = roots.map(_.name).zip(rootKeys).zip(schemas).map { case ((name, key), columns) => RootSchema(key, name, columns) },
        steps    = analyzed,
        outputs  = outputs,
        warnings = warnings,
        describe = toAnalyzeStepResponse
      )
    }
  }

  private def rootNotFound(idx: Int, id: String): ServiceError = ServiceError.NotFound(s"${PipelineService.rootAddress(idx)}: data source not found: $id")

  /** Resolves EVERY root, in request order — a failure names the offending root's
   *  address (task 6b.4a). */
  private def resolveAllProposalRoots(
      proposal: PipelineProposal,
      user:     AuthenticatedUser,
      unit:     SchemaUnit
  ): Future[Either[ServiceError, Vector[PendingRoot]]] =
    proposal.roots.zipWithIndex.foldLeft(Future.successful[Either[ServiceError, Vector[PendingRoot]]](Right(Vector.empty))) {
      case (acc, (root, idx)) =>
        acc.flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(soFar) => resolveOneProposalRoot(root, idx, proposal.pipelineName, user, unit).map(_.map(soFar :+ _))
        }
    }

  private def resolveOneProposalRoot(
      source:       PipelineProposalSource,
      idx:          Int,
      fallbackName: String,
      user:         AuthenticatedUser,
      unit:         SchemaUnit
  ): Future[Either[ServiceError, PendingRoot]] =
    source.sourceId match {
      case Some(id) =>
        dataSourceRepo.findByIdOwned(DataSourceId(id), user).map {
          case None     => Left(rootNotFound(idx, id))
          // HEL-904 4.1/4.3: no companion DataType to look up — the schema lives inline.
          case Some(ds) => Right(PendingRoot(ds.name, Left(ds.id)))
        }
      case None =>
        resolveInlineSourceSchema(source, fallbackName, user, PipelineService.rootAddress(idx), unit)
          .map(_.map { case (name, columns) => PendingRoot(name, Right(columns)) })
    }

  /** Same allow-list check `addStep` already performs (`PipelineStepKind.All.contains`)
   *  before a single step write — generalized here to every entry in a proposal's
   *  `steps` array, since `analyzeProposal` is the first caller to feed
   *  `toAnalyzeStepResponse` steps that never passed through that per-write gate. */
  private def validateStepKinds(steps: Vector[CreatePipelineTransactionalStepRequest]): Either[ServiceError, Unit] =
    steps.find(s => !PipelineStepKind.All.contains(s.`type`)) match {
      case Some(bad) =>
        Left(ServiceError.BadRequest(
          s"Invalid step type '${bad.`type`}'. Allowed values: ${PipelineStepKind.All.toSeq.sorted.mkString(", ")}"
        ))
      case None => Right(())
    }

  /** Inline-source branch of `resolveOneProposalRoot` (design.md D2). Every
   *  connector-backed case (`sql`/`rest_api`/`static`) checks its matching config
   *  `Option` for `None` *before* touching the config value — a recognized `type`
   *  with an absent `config` is a proven-reachable, structurally-valid-per-schema
   *  wire state (`PipelineProposalProtocol`'s hand-written reader independently maps
   *  an absent `"config"` key to `None` per branch), never a `.get`/unguarded match
   *  that would throw and surface as an unhandled 500. */
  private def resolveInlineSourceSchema(
      source:       PipelineProposalSource,
      fallbackName: String,
      user:         AuthenticatedUser,
      address:      String,
      unit:         SchemaUnit
  ): Future[Either[ServiceError, (String, Vector[SchemaField])]] = {
    val name = source.name.getOrElse(fallbackName)
    // HEL-1073 design.md Decision 2: canonicalize before matching so a "static" inline
    // type resolves the same branch as "dataset".
    source.`type`.map(DataSourceKind.canonicalize) match {
      case Some(DataSourceKind.Sql) =>
        source.sqlConfig match {
          case None =>
            Future.successful(Left(ServiceError.BadRequest("inline 'sql' source requires a 'config' object")))
          case Some(payload) =>
            SqlSourceConfigPayload.toDomainChecked(payload).flatMap(c => ReadOnlySqlGuard.check(c.query, c.dialect).flatMap(_ => SqlConnectorDriver.validateConfigShape(c)).map(_ => c)) match {
              case Left(err) =>
                Future.successful(Left(ServiceError.BadRequest(err)))
              case Right(domainConfig) =>
                // HEL-952 design.md Decision 4a: reuses the SAME sqlResolveHost/sqlIsBlocked
                // override `sourceService` was constructed with (Option-guarded — this
                // constructor param is nullable, matching every other optional collaborator in
                // this file), rather than always falling back to real DNS/denylist here.
                // HEL-2000 D2: the service's rows claim too; a null service falls back to the default.
                val (resolveHost, isBlocked, claim) = Option(sourceService) match {
                  case Some(svc) => (svc.sqlResolveHost, svc.sqlIsBlocked, svc.sqlRowsClaim)
                  case None      => (ContentSourceSupport.defaultResolveHost _, (h: String, addr: InetAddress) => ContentSourceSupport.isBlockedAddress(addr), SqlRowsClaim.default)
                }
                SqlConnectorDriver.inferSchema(domainConfig, ConnectorResolveContext.Internal, resolveHost, isBlocked, unit.sqlRowsClaimOr(claim)).map {
                  case Left(err)     => Left(SourceReadRefusal.connectorFailure(err))
                  case Right(schema) => Right((name, toSchemaFields(schema)))
                }
            }
        }
      case Some(DataSourceKind.RestApi) =>
        // HEL-822 design.md Decision 1c revised (round-3 CR3): a bare `url` resolves
        // ephemerally (never persists a Connector — a pipeline proposal is provisional); a
        // `connectorId` resolves the real Connector, ownership-scoped to the acting user.
        // HEL-829: `source.restConfig` is now `ProposalRestApiConfig` (task 1.1) — it has no
        // `auth` field at all (structurally incapable of carrying one, unlike the old
        // `RestApiConfigPayload`), so the `auth`-rejection guard that used to be needed here is
        // now enforced by the type itself. `RestApiConfigPayload.toDomain` still requires the
        // old shape, so the `connectorId`-branch payload is converted via
        // `ProposalRestApiConfig.toRestApiConfigPayload` first.
        source.restConfig match {
          case None =>
            Future.successful(Left(ServiceError.BadRequest("inline 'rest_api' source requires a 'config' object")))
          case Some(payload) =>
            // HEL-1900: a malformed pagination is refused before the connectorId/url split.
            PipelineProposalService.paginationProblem(payload, address).orElse(ProposalRateLimit.problem(payload, address)) match {
              case Some(problem) => Future.successful(Left(problem))
              case None =>
                Option(connector) match {
                  case None =>
                    Future.successful(Left(ServiceError.InternalError("REST connector not configured")))
                  case Some(c) =>
                    (payload.connectorId, payload.url) match {
                      case (Some(_), Some(_)) =>
                        Future.successful(Left(ServiceError.BadRequest("provide exactly one of connectorId or url")))
                      case (None, None) =>
                        Future.successful(Left(ServiceError.BadRequest("Missing required fields: connectorId or url")))
                      case (Some(_), None) =>
                        RestApiConfigPayload.toDomain(ProposalRestApiConfig.toRestApiConfigPayload(payload)) match {
                          case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
                          case Right(domainConfig) =>
                            // HEL-2227 D4: derived like create, before any read; no derivation wired fails closed, never reads underived.
                            Option(sourceService).fold(Future.successful[Either[ServiceError, RestApiConfig]](Left(ServiceError.InternalError("REST source derivation not configured")))) { svc =>
                              svc.sheetsDerivation.derive(domainConfig, user)
                            }.flatMap {
                              case Left(err) => Future.successful(Left(err))
                              case Right(derived) =>
                                c.inferSchema(derived, ConnectorResolveContext.Owned(user), unit).map {
                                  case Left(err)     => Left(SourceReadRefusal.connectorFailure(err))
                                  case Right(schema) => Right((name, toSchemaFields(schema)))
                                }
                            }
                        }
                      case (None, Some(url)) =>
                        val ephemeral = RestEphemeral.build(ProposalRestApiConfig.toRestApiConfigPayload(payload))
                        c.inferSchemaEphemeral(ephemeral, unit, Some(user.id)).map {
                          case Left(err)     => Left(SourceReadRefusal.connectorFailure(err))
                          case Right(schema) => Right((name, toSchemaFields(schema)))
                        }
                    }
                }
            }
        }
      case Some(DataSourceKind.Dataset) =>
        source.staticConfig match {
          case None =>
            Future.successful(Left(ServiceError.BadRequest("inline 'static' source requires a 'config' object")))
          case Some(payload) =>
            // HEL-906 cycle 4 (evaluation-3.md CR2): `c.type` is caller-supplied inline config
            // over the wire (analyze-proposal's inline static-source dry-analyze path) --
            // canonicalize before it becomes part of the projected schema, same as
            // DataSourceService.createStatic and PipelineAnalyzeService's producers.
            Future.successful(Right((name, payload.columns.map(c => SchemaField(c.name, DataFieldType.canonicalizeLegacy(c.`type`))))))
        }
      case Some(DataSourceKind.Csv) =>
        Future.successful(Left(ServiceError.BadRequest(
          "inline csv sources cannot be dry-analyzed — upload the file first (create the source) or reference its sourceId"
        )))
      case _ =>
        Future.successful(Left(ServiceError.BadRequest("source must reference an existing sourceId or declare an inline type")))
    }
  }

  private def toSchemaFields(schema: InferredSchema): Vector[SchemaField] =
    schema.fields.map(f => SchemaField(f.name, DataFieldType.asString(f.dataType))).toVector
}
