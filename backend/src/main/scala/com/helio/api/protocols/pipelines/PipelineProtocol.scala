package com.helio.api.protocols.pipelines

import com.helio.api.protocols.sources.{DataSourceProtocol, RestApiConfigPayload, SqlSourceConfigPayload, StaticDataPayload}
import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import com.helio.domain.json.CuratedDecode.curatedDecodeError
import spray.json._
import scala.collection.mutable

/** `steps`/`outputs` (HEL-906 task 3.1, additive): the single-call transactional pipeline
 *  creation shape. `steps` are built in array order; each carries a request-scoped `clientId`
 *  (never persisted) so a later step's `parentStepId` can target an EARLIER step in the SAME
 *  request before either has a real, server-assigned id -- `parentStepId` absent means "extend
 *  the trunk from wherever pipeline creation left off" (root, since a freshly created pipeline
 *  has no steps yet); a `parentStepId` present must resolve to an earlier step's `clientId` in
 *  this same request (a 400 if it doesn't -- forward/self/unknown references are all rejected).
 *  `outputs`' `nodeStepClientId` follows the identical resolve-by-`clientId` rule, `None` meaning
 *  the pipeline's raw source. Failure at ANY step or Output (a bad step type/config, an
 *  unresolvable `parentStepId`/`nodeStepClientId`, an invalid Output kind or `fieldMapping`)
 *  rolls back the ENTIRE call -- ratified as a single real Slick transaction (design.md D3,
 *  option iii) spanning `PipelineRepository`/`PipelineStepRepository`/`OutputRepository`
 *  (`PipelineRepository.runTransactionally`, `DbContext.withUserContext`), not a
 *  compensating-delete of the just-created pipeline row. The compensating-delete approach was
 *  an earlier cycle's implementation and was deleted outright once the real transaction
 *  shipped -- see `PipelineCreateTransaction.createTransactional`'s doc. */
/** `rootClientId` (HEL-913 task 7.3a, R13): names WHICH `roots[]` element (by ITS `clientId`)
 *  this PARENTLESS step attaches to, when the request carries more than one root. Meaningless
 *  (and rejected, see `PipelineCreateTransaction.buildStepsAction`) alongside a non-absent `parentStepId`
 *  -- a step with a parent inherits its root implicitly. With a single root, both absent still
 *  resolves unambiguously to that one root (unchanged pre-multi-root behavior). With more than
 *  one root, a parentless step naming NEITHER, or naming an unresolvable `rootClientId`, is each
 *  a named `BadRequest` -- never a silent default to `roots[0]` (the HEL-620 defect class). */
final case class CreatePipelineTransactionalStepRequest(
    clientId: String,
    `type`: String,
    config: JsObject,
    parentStepId: Option[String] = None,
    enabled: Option[Boolean] = None,
    rootClientId: Option[String] = None
)
/** `rootClientId` (HEL-913 task 7.3a-i, R13 extended to Outputs): names WHICH `roots[]` element
 *  this root-bound (`nodeStepClientId` absent) Output attaches to, under the identical rules
 *  `CreatePipelineTransactionalStepRequest.rootClientId` documents -- meaningless (rejected)
 *  alongside a non-absent `nodeStepClientId`, required (named `BadRequest` if absent OR
 *  unresolvable) when the request carries more than one root, and unambiguous when it carries
 *  exactly one. */
final case class CreatePipelineTransactionalOutputRequest(
    nodeStepClientId: Option[String],
    kind: String,
    name: String,
    config: Option[JsObject] = None,
    rootClientId: Option[String] = None
)
/** One element of `CreatePipelineRequest.roots` (HEL-913 R8/R13), and the `add_root`/`POST
 *  /api/pipelines/:id/roots` request body -- the SAME shape for both (R6: "one shape, not
 *  two"). `sourceId` names an EXISTING caller-owned DataSource. Task 7.1a: the OTHER branch,
 *  an inline source spec, mirrors `PipelineProposalSource`'s Option-per-kind pattern -- `type`
 *  (`sql`/`rest_api`/`static`; `csv` is deliberately NOT supported inline, mirroring
 *  `PipelineProposalService.resolveSource`'s own documented gap: no bytes channel exists in a
 *  JSON body for the upload path), `name` for the new source, and exactly one of
 *  `sqlConfig`/`restConfig`/`staticConfig` populated matching `type`. Exactly one of `sourceId`
 *  or `type` must be given (`PipelineRootWrites.resolveOneRootSourceId`'s D1-style mutual-
 *  exclusivity check); neither or both is a named 400. `clientId` (R13) is OPTIONAL and lets a
 *  `steps[]`/`outputs[]` entry in the SAME request name this root via `rootClientId`. */
final case class CreatePipelineRootRequest(
    sourceId: Option[String] = None,
    `type`: Option[String] = None,
    name: Option[String] = None,
    sqlConfig: Option[SqlSourceConfigPayload] = None,
    restConfig: Option[RestApiConfigPayload] = None,
    staticConfig: Option[StaticDataPayload] = None,
    clientId: Option[String] = None
)
/** HEL-913 task 7.1 (design.md decision 11, "no deprecation"): `roots` REPLACES the scalar
 *  `sourceDataSourceId` outright -- there is no accepted alias and no default. A caller omitting
 *  `roots` or supplying the legacy scalar field gets a named 400
 *  (`PipelineService.create`/`RequestValidation`), never a silently-empty pipeline and never a
 *  tolerated legacy branch. See `specs/pipeline-create-api/spec.md`'s "A legacy scalar
 *  sourceDataSourceId body is rejected" scenario. */
final case class CreatePipelineRequest(
    name: String,
    roots: Vector[CreatePipelineRootRequest],
    tag: Option[String] = None,
    steps: Vector[CreatePipelineTransactionalStepRequest] = Vector.empty,
    outputs: Vector[CreatePipelineTransactionalOutputRequest] = Vector.empty
)
final case class UpdatePipelineRequest(name: String)
/** `id`/`dataSourceId`/`dataSourceName` per root, in `position` order (HEL-913 task 7.2). */
final case class PipelineRootSummaryResponse(
    id: String,
    dataSourceId: String,
    dataSourceName: String
)
/** `DELETE /api/pipelines/:id/roots/:rootId` response (HEL-913 task 7.4/7.5, R7 phase 2 step 3 --
 *  "report the placement count of the Outputs about to be deleted", mirroring
 *  `DeletePipelineStepResponse`'s report-what-was-removed convention). `removedStepCount` is
 *  every step deleted with this root (its root-level step and its full descendant subtree, not
 *  just the trunk); `removedOutputCount` is every Output deleted as a consequence (step-bound
 *  Outputs on a doomed step, or root-bound Outputs on this root), computed BEFORE the delete so
 *  a DB-level cascade never produces a report that undercounts. */
final case class RemovePipelineRootResponse(removedStepCount: Int, removedOutputCount: Int)
/** Field notes live here, not beside the fields: scripts/check-schema-drift.mjs extracts case class fields with a
 *  regex that stops at the first closing round bracket and splits on commas, so any comment inside the parameter
 *  list would hide later fields from the schemas/pipelines/pipeline-summary.schema.json check.
 *
 *  HEL-913 task 7.2a: `sourceDataSourceId`/`sourceDataSourceName` were REMOVED outright, the Stage-1 scalar
 *  convenience pair naming the lowest-positioned root's source. proposal.md says the single-source read path is
 *  deleted, not kept as a fallback, and R3 bans a response shape re-encoding that position means something: the
 *  lowest-positioned root is not one of R3's three permitted deterministic tiebreaks. `roots[]` is the only
 *  source-list shape now; a caller wanting the first root's source reads `roots.head` explicitly, which states the
 *  assumption instead of hiding it in a field name.
 *
 *  HEL-873: `lastRunTruncated` absent means not recorded, mirroring `PipelineRunRecord.truncation`'s absence
 *  semantics, never rendered as not truncated.
 *
 *  HEL-1579 and V135: `lastRunStepRowCounts` is the latest run's per-step row counts, step id to count. Absent
 *  means not recorded: never run, or the latest run failed, was blocked or reaped. Never rendered as zero.
 *
 *  HEL-1022: `updatedAt` is last edited, distinct from `lastRunAt` which means last run and is `None` for a
 *  never-run pipeline; it is the field the list view's default recency sort actually needs.
 *
 *  HEL-1629: `fingerprint` (the `pipeline` patch-set fingerprint the draft save compares, `v1:` + sha256) is present ONLY on
 *  `GET /api/pipelines/:id`; HEL-2077: `accessRole` (`owner`, `editor` or `viewer`) is set on every item of `GET /api/pipelines` and
 *  nowhere else; with `?definition=true` the same response also carries `definition`
 *  (`{steps, outputs}`) read from the SAME snapshot, which is what a draft is based on. The list never carries either.
 *
 *  HEL-2288: `billedSourceIds`, the billed sources the pipeline uses as a root or a step input, is on the single read and the rename
 *  answer (the client replaces its stored pipeline with that), omitted when there is none, never on lists. */
final case class PipelineSummaryResponse(
    id: String,
    name: String,
    roots: Vector[PipelineRootSummaryResponse],
    lastRunStatus: Option[String],
    lastRunAt: Option[String],
    lastRunRowCount: Option[Long],
    lastRunTruncated: Option[Boolean] = None,
    lastRunStepRowCounts: Option[Map[String, Long]] = None,
    ownerId: Option[String] = None,
    tag: Option[String] = None,
    createdAt: String = "",
    updatedAt: String = "",
    fingerprint: Option[String] = None,
    definition: Option[JsValue] = None,
    accessRole: Option[String] = None,
    billedSourceIds: Option[Vector[String]] = None
)

/** `PipelineProtocol extends PipelineStepProtocol with PipelineAnalyzeProtocol`
 *  because the typed per-step `*Config` formatters live in
 *  `PipelineStepProtocol`; the analyze API types/formats themselves live in
 *  `PipelineAnalyzeProtocol` (extracted per HEL-221 design.md decision 8 —
 *  behavior-preserving file split to keep both files under the 250-line soft
 *  budget). HEL-904 task 4.1: `DataTypeProtocol` mixin removed outright —
 *  DataTypes no longer exist. */
trait PipelineProtocol
    extends SprayJsonSupport
    with DefaultJsonProtocol
    with PipelineStepProtocol
    with PipelineAnalyzeProtocol
    // HEL-913 task 7.1a: needed for `CreatePipelineRootRequest`'s inline-source fields
    // (`sqlConfig`/`restConfig`/`staticConfig`) -- mirrors PipelineProposalProtocol's existing
    // `extends DataSourceProtocol` for the identical reason (JsonProtocols.scala:33).
    with DataSourceProtocol {

  implicit val createPipelineTransactionalStepRequestFormat: RootJsonFormat[CreatePipelineTransactionalStepRequest] =
    jsonFormat6(CreatePipelineTransactionalStepRequest.apply)
  implicit val createPipelineTransactionalOutputRequestFormat: RootJsonFormat[CreatePipelineTransactionalOutputRequest] =
    jsonFormat5(CreatePipelineTransactionalOutputRequest.apply)
  implicit val createPipelineRootRequestFormat: RootJsonFormat[CreatePipelineRootRequest] =
    jsonFormat7(CreatePipelineRootRequest.apply)
  // Hand-rolled (not jsonFormat5): spray-json's macro-generated format does NOT apply a case
  // class's Scala default value for a missing non-`Option` field (only `Option` fields default
  // to `None` when absent) -- `steps`/`outputs` being `Vector[...] = Vector.empty` preserves the
  // pre-HEL-906 "no steps/outputs key at all" simple-create shape for THOSE two fields.
  // `roots` is deliberately NOT given the same treatment (HEL-913 task 7.1, design.md decision
  // 11 "no deprecation"): an absent `roots` key must fail to decode -- `curatedDecodeError("roots is required")`
  // (HEL-1924: a `DeserializationException`; the former `obj.fields("roots")` threw a `NoSuchElementException`
  // whose text the 400 echoed) which `RejectionHandler` converts to the named 400 the spec's "A legacy scalar
  // sourceDataSourceId body is rejected" scenario requires. A LEGACY body supplying the old
  // scalar `sourceDataSourceId` and omitting `roots` therefore 400s exactly the same way as one
  // omitting `roots` for any other reason -- there is no separate legacy-detection branch,
  // because there is no accepted legacy shape to detect. */
  implicit val createPipelineRequestFormat: RootJsonFormat[CreatePipelineRequest] = new RootJsonFormat[CreatePipelineRequest] {
    override def write(r: CreatePipelineRequest): JsValue = JsObject(
      "name" -> JsString(r.name),
      "roots" -> r.roots.toJson,
      "tag" -> r.tag.map(JsString(_)).getOrElse(JsNull),
      "steps" -> r.steps.toJson,
      "outputs" -> r.outputs.toJson
    )
    override def read(json: JsValue): CreatePipelineRequest = {
      val obj = json.asJsObject
      CreatePipelineRequest(
        name  = obj.fields.getOrElse("name", curatedDecodeError("name is required")).convertTo[String],
        roots = obj.fields.getOrElse("roots", curatedDecodeError("roots is required")).convertTo[Vector[CreatePipelineRootRequest]],
        tag   = obj.fields.get("tag").flatMap {
          case JsNull => None
          case other  => Some(other.convertTo[String])
        },
        steps   = obj.fields.get("steps").map(_.convertTo[Vector[CreatePipelineTransactionalStepRequest]]).getOrElse(Vector.empty),
        outputs = obj.fields.get("outputs").map(_.convertTo[Vector[CreatePipelineTransactionalOutputRequest]]).getOrElse(Vector.empty)
      )
    }
  }
  implicit val updatePipelineRequestFormat: RootJsonFormat[UpdatePipelineRequest] = jsonFormat1(UpdatePipelineRequest.apply)
  implicit val pipelineRootSummaryResponseFormat: RootJsonFormat[PipelineRootSummaryResponse] =
    jsonFormat3(PipelineRootSummaryResponse.apply)
  implicit val removePipelineRootResponseFormat: RootJsonFormat[RemovePipelineRootResponse] =
    jsonFormat2(RemovePipelineRootResponse.apply)
  implicit val pipelineSummaryResponseFormat: RootJsonFormat[PipelineSummaryResponse] = jsonFormat16(PipelineSummaryResponse.apply)

  implicit val assertionFailureDetailFormat: RootJsonFormat[AssertionFailureDetail] =
    jsonFormat4(AssertionFailureDetail.apply)
  implicit val assertionSummaryFormat: RootJsonFormat[AssertionSummary]           = jsonFormat4(AssertionSummary.apply)
  implicit val assertionStatusResponseFormat: RootJsonFormat[AssertionStatusResponse] =
    jsonFormat3(AssertionStatusResponse.apply)
  implicit val runSubmitResponseFormat: RootJsonFormat[RunSubmitResponse] = jsonFormat1(RunSubmitResponse.apply)
  implicit val runStatusResponseFormat: RootJsonFormat[RunStatusResponse] = new RootJsonFormat[RunStatusResponse] {
    def write(r: RunStatusResponse): JsValue = {
      val fields = mutable.Map[String, JsValue](
        "runId"  -> JsString(r.runId),
        "status" -> JsString(r.status)
      )
      r.rows.foreach(v     => fields("rows")     = v)
      r.error.foreach(v    => fields("error")    = JsString(v))
      r.rowCount.foreach(v => fields("rowCount") = JsNumber(v))
      r.rowsTruncated.foreach(v => fields("rowsTruncated") = JsBoolean(v))
      JsObject(fields.toMap)
    }
    def read(json: JsValue): RunStatusResponse = {
      val obj = json.asJsObject
      RunStatusResponse(
        runId    = obj.fields("runId").convertTo[String],
        status   = obj.fields("status").convertTo[String],
        rows     = obj.fields.get("rows"),
        error    = obj.fields.get("error").map(_.convertTo[String]),
        rowCount = obj.fields.get("rowCount").map(_.convertTo[Int]),
        rowsTruncated = obj.fields.get("rowsTruncated").map(_.convertTo[Boolean])
      )
    }
  }

  implicit val finishedRunSummaryFormat: RootJsonFormat[FinishedRunSummary] = jsonFormat3(FinishedRunSummary.apply)
  implicit val latestRunResponseFormat: RootJsonFormat[LatestRunResponse] = jsonFormat6(LatestRunResponse.apply)

  // HEL-861: MUST be declared ABOVE runResultResponseFormat -- implicit vals in a spray-json
  // protocol trait initialize in declaration order, so declaring this after runResultResponseFormat
  // compiles but yields a null implicit at runtime.
  implicit val truncatedReadResponseFormat: RootJsonFormat[TruncatedReadResponse] =
    jsonFormat8(TruncatedReadResponse.apply)
  implicit val runResultResponseFormat: RootJsonFormat[RunResultResponse] = jsonFormat12(RunResultResponse.apply)

  // HEL-873: MUST be declared here -- AFTER truncatedReadResponseFormat (RunTruncationRecord's
  // own dependency) and therefore also after (not before) pipelineRunRecordFormat's original
  // declaration point above; moved down for exactly this reason.
  implicit val pagingStopResponseFormat: RootJsonFormat[PagingStopResponse] = jsonFormat7(PagingStopResponse.apply)
  implicit val runTruncationRecordFormat: RootJsonFormat[RunTruncationRecord] = jsonFormat5(RunTruncationRecord.apply)
  implicit val pipelineRunRecordFormat: RootJsonFormat[PipelineRunRecord] = jsonFormat11(PipelineRunRecord.apply)

  // HEL-906 cycle 10: same declaration-order constraint as above -- both depend on
  // runResultResponseFormat already being in scope.
  implicit val outputPreviewEntryFormat: RootJsonFormat[OutputPreviewEntry] = jsonFormat2(OutputPreviewEntry.apply)
  implicit val pipelinePreviewResponseFormat: RootJsonFormat[PipelinePreviewResponse] = jsonFormat1(PipelinePreviewResponse.apply)
}
