package com.helio.services.pipelines

import com.helio.domain.connectors.{RemoteErrorText, SchemaUnit}
import com.helio.services.ServiceError
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.services.sources.{DataSourceService, HeldColumns, SourceService, StoredSchemaLists, StoredSchemaRef}
import com.helio.api.protocols.sources.{CreateSourceRequest, RestApiConfigPayload, SqlCreateSourceRequest, SqlSourceConfigPayload, StaticDataPayload, StaticDataSourceRequest}
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, DataSourceKind}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}

import scala.concurrent.{ExecutionContext, Future}

/** HEL-1638: one root's schema as apply would persist it, for the propose-time dry run. Shared by the pipeline proposal
 *  path (`PipelineProposalService`) and the patch-set pipeline-create resolver, each of which maps its own root type to a
 *  [[PipelineRootDryRun.Spec]]; the inline create checks and the (budgeted) live schema fetch are the same functions
 *  `createStatic`/`createSql`/`createRest` call, so the dry run cannot drift from apply. `sourceService` may be null
 *  (no SourceService wired): an inline rest/sql root then fails like apply's own "unavailable" guard. */
private[services] final class PipelineRootDryRun(
    dataSourceRepo: DataSourceRepository,
    sourceService: SourceService,
    sourceFetchBudget: SourceFetchBudget
)(implicit ec: ExecutionContext) {
  import PipelineRootDryRun._

  /** `address` prefixes this root's own messages (`roots[0]`); `notFound` and `inlineCsv` are the caller's messages for those
   *  two cases (the proposal and the transactional create word them differently). `chargeFetches` false skips the C12
   *  budget (apply-time re-runs: the propose that preceded them was charged). */
  def rootSchema(spec: Spec, address: String, user: AuthenticatedUser, unit: SchemaUnit, chargeFetches: Boolean, notFound: String, inlineCsv: ServiceError): Future[Either[ServiceError, Root]] = {
    val beforeFetch: () => Either[ServiceError, Unit] = () => if (chargeFetches) sourceFetchBudget.charge(user) else Right(())
    def inline(r: Either[ServiceError, SourceService.InlineDryRunSchema]): Either[ServiceError, Root] =
      r.map(x => Root(x.schema, x.fetchError.map(RemoteErrorText.cap)))
    spec match {
      case Spec.Existing(id) =>
        // HEL-2238 D1: ownership only; the stored list, when an Output needs it, comes from [[withStoredLists]] under one claim.
        dataSourceRepo.findByIdOwned(DataSourceId(id), user).map {
          case None     => Left(ServiceError.NotFound(notFound))
          case Some(_)  => Right(Root(Vector.empty))
        }
      case Spec.Csv => Future.successful(Left(inlineCsv))
      case Spec.Static(name, cfg) =>
        Future.successful(
          DataSourceService.validateStatic(StaticDataSourceRequest(name, DataSourceKind.Dataset, cfg.columns, cfg.rows), DataSourceService.DatasetMaxRows)
            .map(checked => Root(checked.fields))
        )
      case Spec.Sql(name, cfg) =>
        if (sourceService == null) Future.successful(Left(unavailable))
        else sourceService.dryRunSqlSchema(SqlCreateSourceRequest(name, DataSourceKind.Sql, cfg), user, unit, beforeFetch).map(inline)
      case Spec.Rest(name, cfg) =>
        if (sourceService == null) Future.successful(Left(unavailable))
        else sourceService.dryRunRestSchema(CreateSourceRequest(name, DataSourceKind.RestApi, cfg, fieldOverrides = None), user, unit, beforeFetch).map(inline)
      case Spec.Invalid(err) => Future.successful(Left(err))
    }
  }

  private val storedLists = new StoredSchemaLists(dataSourceRepo)

  /** HEL-2238 D2: `roots` are [[rootSchema]]'s answers for `specs` (an existing root's schema is empty there). When `needLists` (the request has Outputs),
   *  every existing root's stored column list, and every `secondary` source's (HEL-2239: in the same claim, a second one would be hold-and-wait), is read
   *  once ([[StoredSchemaLists]]), `f` runs with the filled roots and the secondary schemas, and the claim is released when `f` ends: a dry run's before
   *  anything is written. Without Outputs `f` runs at once on the roots as they are, no list read and no claim. `notFound` words the answer for a root that
   *  vanished since its ownership check. */
  def withStoredLists[A](specs: Vector[Spec], roots: Vector[Root], secondary: Vector[DataSourceId], needLists: Boolean, user: AuthenticatedUser, unit: SchemaUnit, notFound: Int => ServiceError,
      held: HeldColumns = HeldColumns.Empty)(
      f: (Vector[Root], Map[String, Vector[SchemaField]]) => Future[Either[ServiceError, A]]
  ): Future[Either[ServiceError, A]] =
    if (!needLists) f(roots, Map.empty)
    else {
      val scope    = SchemaScope.Owned(user)
      val existing = specs.zipWithIndex.collect { case (Spec.Existing(id), i) => DataSourceId(id) -> i }
      val indexOf  = existing.toMap // the last root naming an id: only used to word a miss
      val refs     = existing.map { case (id, _) => StoredSchemaRef(id, scope, Some(notFound(indexOf(id)))) } ++ secondary.map(StoredSchemaRef(_, scope))
      storedLists.withLists(refs, unit, held) { lists =>
        val filled = roots.zip(specs).map {
          case (root, Spec.Existing(id)) => lists.get(DataSourceId(id), scope).fold(root)(schema => root.copy(schema = schema))
          case (root, _)                 => root
        }
        f(filled, secondary.flatMap(id => lists.get(id, scope).filter(_.nonEmpty).map(id.value -> _)).toMap)
      }
    }
}

private[services] object PipelineRootDryRun {

  /** One root's schema as apply would persist it; `fetchError` is set when an inline rest/sql fetch failed (apply keeps the
   *  source with an empty schema). */
  final case class Root(schema: Vector[SchemaField], fetchError: Option[String] = None)

  sealed trait Spec
  object Spec {
    final case class Existing(id: String) extends Spec
    case object Csv extends Spec
    final case class Static(name: String, config: StaticDataPayload) extends Spec
    final case class Sql(name: String, config: SqlSourceConfigPayload) extends Spec
    final case class Rest(name: String, config: RestApiConfigPayload) extends Spec
    final case class Invalid(error: ServiceError) extends Spec
  }

  private val unavailable: ServiceError = ServiceError.InternalError("Inline root sources are unavailable (no SourceService/DataSourceService configured)")
}
