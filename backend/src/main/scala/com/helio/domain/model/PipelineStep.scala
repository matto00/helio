package com.helio.domain.model

import com.helio.domain.ai.AiStepClient
import com.helio.domain.steps._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import spray.json.{JsObject, JsValue}

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Try}

/** PipelineStep ADT (CS2c-3a cycle 3).
 *
 *  Each step kind is a self-contained module under [[com.helio.domain.steps]]
 *  that owns:
 *
 *    - its typed `*Config` case class
 *    - the `*Step` case class implementing the polymorphic `evaluate` method
 *    - the JSON codec for its config (tolerant read + canonical write)
 *    - a [[PipelineStep.Companion]] entry registered with [[PipelineStep.Registry]]
 *
 *  Cycle 1 introduced the typed ADT and centralized handlers + codec. Cycle 3
 *  moved each kind's config, `evaluate` and config codec into one step file
 *  plus one [[PipelineStep.Registry]] line. That is not the whole cost of a
 *  new kind: many other sites still enumerate kinds by hand (see
 *  [[PipelineStepKind.All]] for that drift surface).
 *
 *  The trait is intentionally NOT `sealed`: Scala 2 constrains sealed-trait
 *  subclasses to the same compilation unit, which would defeat the per-file
 *  refactor. So the compiler checks no `match` over step subtypes for
 *  exhaustiveness: a kind missing from a hand-written match is caught, if at
 *  all, by a registry-driven test or at runtime (see [[PipelineStepKind.All]]
 *  for which tests exist).
 *
 *  Wire shape (unchanged): discriminated union on `type` with a typed `config`
 *  payload. DB shape (unchanged): `pipeline_steps.op` is the kind discriminator
 *  column, `pipeline_steps.config` continues to store the typed config as JSON
 *  text. See [[PipelineStepKind]] for the kind-string constants. */
trait PipelineStep {
  def id: PipelineStepId
  def pipelineId: PipelineId
  def position: Int
  def kind: String
  def createdAt: Instant
  def updatedAt: Instant

  /** Persisted disable/enable flag (HEL-412). Defaults `true` on every
   *  subtype's constructor so pre-existing positional call sites (tests,
   *  DemoData, etc.) that predate this field are unaffected. A disabled step
   *  is dropped from execution, analysis, and preview — see
   *  `pipeline-step-lifecycle` spec. */
  def enabled: Boolean

  /** HEL-904 (Outputs remodel, additive step 1.2): the sibling-scoped parent
   *  this step branches from. `None` means "trunk step, parented off a
   *  pipeline root" — mirrors today's flat `position`-ordered trunk until
   *  the V94 migration backfills this from `position` (tasks.md §2.2) and
   *  `PipelineStepRepository` starts reading tree order instead of flat
   *  position (§1.6). Defaults `None` so every pre-existing positional call
   *  site keeps compiling.
   *
   *  HEL-913: this trait carries NO root reference of its own — a `None`
   *  here is NOT self-sufficiently "the pipeline's raw root" under
   *  multi-root. The step's root is paired externally via [[NodeRef]]
   *  (`model.scala`, `rootId: Option[PipelineRootId]`) and persisted on
   *  `PipelineStepRow.rootId` (`pipeline_steps.root_id`, V98's CHECK:
   *  `(parent_step_id IS NULL) = (root_id IS NOT NULL)`), never inferred
   *  from this field's absence alone. */
  def parentStepId: Option[PipelineStepId]

  /** Apply this step to the input rows.
   *
   *  Polymorphic per kind — pure-sync steps wrap their result in
   *  `Future.successful` and ignore `ctx`; async / repo-touching steps
   *  (currently [[steps.JoinStep]] and [[steps.UnionStep]]) consume
   *  `ctx.dataSourceRepo` to load a second source's rows. The uniform
   *  `Future` return shape is the cost of the polymorphic interface and the
   *  trade-off the cycle-3 refactor accepted to land the per-step-file
   *  structure. */
  def evaluate(rows: Seq[Map[String, Any]], ctx: PipelineExecutionContext)(implicit
      ec: ExecutionContext
  ): Future[Seq[Map[String, Any]]]

  /** This step's own typed `*Config`, type-erased.
   *
   *  HEL-814: the run path needs each step's RAW config text to evaluate the
   *  same required-config declaration the analyze path evaluates (D3's
   *  "single source of truth" — the two surfaces cannot disagree because they
   *  run the same predicate over the same representation). The engine gets
   *  there via `companion.encodeConfig(step.configValue)`, which keeps the
   *  whole check inside `com.helio.domain` rather than reaching up into the
   *  protocol layer for it. Every subtype implements this as `= config`. */
  def configValue: Any
}

/** Resources the engine threads through every step. Kept minimal — add fields
 *  here only when a future step kind actually needs them. */
final case class PipelineExecutionContext(
    dataSourceRepo: DataSourceRepository,
    /** Loader for a [[DataSource]]'s rows. Used by [[steps.JoinStep]] and
     *  [[steps.UnionStep]] (to pull a second source's rows — static / csv).
     *  Lives on the context so the engine can decide the loader implementation without
     *  every step file needing to know about it. */
    loadSource: DataSource => Future[Seq[Map[String, Any]]],
    /** Mutable output sink [[steps.AssertStep]] records its evaluated
     *  [[AssertionResult]]s into (HEL-509 / 419-B, design.md Decision 4).
     *  Defaults to a fresh, unread sink so every existing direct construction
     *  of this context is unaffected. */
    assertionSink: AssertionSink = new AssertionSink,
    /** HEL-911 (design.md Engine contract item 8): resolves a `lane`-kind
     *  `secondaryInput`'s referenced step id to that node's already-evaluated
     *  post-evaluation frame, WITHOUT re-evaluating it -- used by
     *  [[steps.JoinStep]] / [[steps.UnionStep]] / [[steps.LookupStep]]. Defaults to
     *  a function returning `None` so every existing direct construction of this
     *  context (tests, `previewStep` before this ticket) keeps compiling;
     *  `InProcessPipelineEngine.executeTree` supplies the real implementation,
     *  backed by the in-progress `nodeOutcomes` map. */
    resolveLane: String => Option[Seq[Map[String, Any]]] = (_: String) => None,
    /** HEL-1100 (design.md Decision 2): the deferred write-back output parameter an
     *  `upsertsource` step's `evaluate` records its [[PendingWrite]] into, mirroring
     *  `assertionSink`'s convention exactly. Defaults to a fresh, unread sink so every
     *  existing direct construction of this context (tests, preview) keeps compiling. */
    writeBackSink: WriteBackSink = new WriteBackSink,
    /** HEL-1106 (design.md D2): the injectable model-call seam every AI-backed step
     *  (`analyzewithai`, and HEL-1107's `generatetext`) calls through. Defaults to
     *  [[AiStepClient.Unavailable]] so every existing direct construction of this context
     *  (tests, preview) keeps compiling and degrades to a named `ai-unavailable` failure rather
     *  than an NPE. `InProcessPipelineEngine.makeContext` threads the real implementation. */
    aiClient: AiStepClient = AiStepClient.Unavailable,
    /** HEL-1108 (design.md D2): the pipeline OWNER's user id (never the triggering caller's, per
     *  HEL-1100 D5) -- threaded per-execution rather than stored on the engine, since the engine
     *  is constructed once for the process lifetime while ownership varies per run. Populated
     *  into `AiStepRequest.ownerUserId` by the AI steps so `ClaudeAiStepClient.complete`'s tier
     *  gate can key on it. Defaults to `None` so every existing direct construction of this
     *  context (tests, the test-only flat `executeWithStepCounts` path) keeps compiling; a `None`
     *  owner is treated as NOT PERMITTED by the gate, never exempt (D8/3.5c). */
    ownerUserId: Option[String] = None,
    /** HEL-1630: answers a `source`-kind secondary input (join/union/lookup) from rows the caller already holds,
     *  so the live draft preview never reads a data source. `None` (every run and the saved preview) keeps today's
     *  `findByIdInternal` + `loadSource` read; see [[secondaryRows]]. */
    resolveSecondarySource: Option[String => Future[Seq[Map[String, Any]]]] = None,
    /** HEL-1630: the draft preview's per-node output ceiling; HEL-1660 sets it for every run and the saved preview too. `None` stays
     *  unbounded; a row-multiplying step fails before or while materialising once past it, and the engine rejects any
     *  other node over it. */
    maxNodeRows: Option[Int] = None,
    /** HEL-1630: a post-node check of every frame the draft preview produces (`Some(reason)` rejects the node as a step
     *  error). The preview uses it to refuse a cell its wire encoding cannot carry losslessly. `None` for runs. */
    frameGuard: Option[Seq[Map[String, Any]] => Option[String]] = None,
    /** HEL-1630 (owner ruling C6): the draft preview's live-cell budget, cells (rows x columns) held across every frame the
     *  tree walk retains plus the frame a node just produced. A node that would push the total over it fails as that step's
     *  error. Its presence also selects the draft walk order (leaf children before descending). `None` for runs and the
     *  saved preview, which keep their order and are unbounded. */
    maxLiveCells: Option[Long] = None,
    /** HEL-1630 (owner ruling C7): the draft preview's cap on any one text a text-creating step creates (see `StringBudget`). Set with
     *  `maxLiveCells`; the engine turns it into the per-node [[stringBudget]]. `None` for runs and the saved preview. */
    maxStringChars: Option[Int] = None,
    /** HEL-1630 (owner ruling C7): the budget of the node being evaluated, built by the engine per node (never by a caller):
     *  the per-value cap plus a running total bounded by the live-cell headroom, so a step stops while it emits, before the
     *  post-node check could run. `None` for runs and the saved preview. */
    stringBudget: Option[StringBudget] = None,
    /** HEL-1660 (design.md D2): how the row and text guards word a breach. The draft preview keeps its own wording; the run backend sets
     *  [[LimitLabel.Run]]. */
    limitLabel: LimitLabel = LimitLabel.Draft
) {

  /** Rows of a `source`-kind secondary input for a `join`/`union`/`lookup` (`stepKind`), through the one choke point
   *  that decides whether a data source is read. */
  def secondaryRows(dataSourceId: String, stepKind: String)(implicit ec: ExecutionContext): Future[Seq[Map[String, Any]]] =
    resolveSecondarySource match {
      case Some(resolve) => resolve(dataSourceId)
      case None =>
        // Privileged: the pipeline ACL is the gate; the step may reference a source owned by another user.
        dataSourceRepo.findByIdInternal(DataSourceId(dataSourceId)).flatMap {
          case None     => Future.failed(new IllegalArgumentException(s"DataSource not found for $stepKind: $dataSourceId"))
          case Some(ds) => loadSource(ds)
        }
    }
}

object PipelineStep {

  /** Per-kind registry entry. Each step file exports one of these via its
   *  companion object; the [[Registry]] below assembles them. A new step kind
   *  needs a step file with a `Companion` and one line in `Registry`, AND the
   *  hand-enumerated codec, protocol, engine, persistence, migration and
   *  frontend sites described on [[PipelineStepKind.All]]. */
  trait Companion {
    def kind: String

    /** HEL-1136 (design.md Decision 1): this kind's backend-declared display category, exposed
     *  by `GET /api/pipeline-step-catalog`. `None` (the default) is a first-class, permanent
     *  "ungrouped" state (ticket.md owner ruling 2) — NOT a compile error and NOT coerced to a
     *  catch-all group. An ungrouped kind's catalog entry omits this field on the wire entirely
     *  (spray-json drops `None`); see `PipelineStepCatalogProtocol`. */
    def group: Option[StepGroup] = None

    /** HEL-1136: a one-line, user-facing description of what this kind does, written for someone
     *  choosing a step by what it accomplishes rather than by its kind string. Exposed by the
     *  catalog; every registered kind must declare a non-blank one (`PipelineStepCatalogSpec`
     *  fails a companion that leaves this at the default empty string). Defaulted to `""` (rather
     *  than left abstract) so adding this member doesn't itself force-touch all 27 companions in
     *  the same commit as the trait change — task 1.3 still gives each one a real value. */
    def catalogDescription: String = ""

    /** HEL-1136 (design.md Decision 5): whether a client may offer this kind as a choice the user
     *  can successfully create and configure. Defaults `true` so a newly registered kind is
     *  offered unless a companion explicitly opts out — the opposite default would let a new kind
     *  silently vanish from the palette, which the `pipeline-step-catalog-api` spec forbids. `join`
     *  and `groupby` are the two declared exceptions (no authoring surface exists for either). */
    def authorable: Boolean = true

    /** Decode the persisted JSON-text config blob into a typed `*Config`.
     *  Must be tolerant: missing keys yield typed defaults so partial /
     *  legacy rows survive the read path and any required-field violations
     *  surface at execute time (parity with the pre-CS2c-3a engine). */
    def decodeConfig(raw: String): Any

    /** Encode an already-typed config back to JSON text for persistence. */
    def encodeConfig(config: Any): String

    /** Read a JsValue (typed-config payload from the wire) into a
     *  `PipelineStep` subtype, given the row-level metadata. Used by the
     *  protocol layer's discriminated-union read. */
    def readFromWire(json: JsValue): Any

    /** Write a step subtype's config back to JsValue for the wire. */
    def writeToWire(config: Any): JsValue

    /** Strict WRITE-path check of a caller-supplied raw config. `None` means
     *  accept; `Some(message)` rejects the write with a message naming the
     *  offending key and the expected shape. Distinct from `decodeConfig`,
     *  which is contractually tolerant for the READ path (HEL-860) — this
     *  method exists precisely so a mistyped config can be rejected at
     *  create/update time instead of silently decoding to an empty no-op.
     *  Defaults to `None` so existing kinds are unaffected; a step kind opts
     *  into strictness by overriding this in its own file. */
    def validateRawConfig(raw: String): Option[String] = strictDecodeProblem(raw)

    /** HEL-1436 D4: a WRITE-ONLY extra rejection, consulted by [[PipelineStep.rawConfigProblem]]
     *  after `validateRawConfig`. Deliberately NOT part of `validateRawConfig`: analyze and the run
     *  gates (`RunConfigGate`, used by auto-run and the scheduler) call that directly and must keep
     *  admitting configs stored before this check existed. Default `None`. */
    def writeConfigProblem(raw: String): Option[String] = None

    /** HEL-814 D2: the shared wrong-TYPE rejection, derived from this kind's
     *  own strict decoder so the write path can never reject a shape the read
     *  path accepts, or accept one it rejects. `decodeConfig` raises
     *  `StepConfigTypeMismatch` with a message naming the offending key and
     *  the shape that key expects (per-key, never a shared generic string),
     *  which is prefixed here with the step kind.
     *
     *  Any OTHER decode failure — malformed JSON — returns `None`: that is
     *  the pre-existing "invalid config" category the calling surfaces
     *  already report from the decode `Try` itself, and duplicating it here
     *  would give one root cause two different messages. */
    protected final def strictDecodeProblem(raw: String): Option[String] =
      Try(decodeConfig(raw)) match {
        case Failure(e: StepConfigTypeMismatch) =>
          Some(s"Invalid '$kind' config: ${e.getMessage}")
        case _ => None
      }

    /** HEL-814 D3 — the single per-kind declaration of required configuration,
     *  evaluated against the **raw config string**.
     *
     *  Both the run path (`InProcessPipelineEngine.executeWithStepCounts`,
     *  which obtains the raw text via `encodeConfig(step.configValue)`) and
     *  the analyze path (`StepConfigValidation.validateStepConfig`, which
     *  already holds it) call this one method, so "the two surfaces cannot
     *  disagree" is structural rather than aspirational.
     *
     *  It returns a `Vector[String]` computed from the raw config rather than
     *  a flat list of required field names because requiredness is sometimes
     *  **conditional on another config value** — `stringops.field` is required
     *  by five of the six operations and genuinely unused by `concat` — and
     *  sometimes conditional on a sibling inside a nested array ELEMENT. A
     *  flat required-field list cannot express either, and would be wrong in
     *  one direction or the other for those kinds. See `enumeration.md` for
     *  the per-field table and the spec citation behind every entry.
     *
     *  Scope note: this declaration covers only the fields `enumeration.md`
     *  marks `required`. Values that an existing run/analyze check ALREADY
     *  rejects with a specced message (`window.function`, `fillnull.strategy`,
     *  `datebucket.granularity`, `lookup`/`union` reference ids, ...) are
     *  deliberately not re-declared here — a second, blunter message would
     *  replace a specced one. */
    def requiredConfigProblems(raw: String): Vector[String] = Vector.empty
  }

  /** Registry of every step kind (kind string → [[Companion]]). The source of
   *  truth for [[PipelineStepKind.All]], [[PipelineStepKind.parseKind]] and
   *  [[companionFor]] (which `PipelineStepConfigCodec.decode` / `encode` call).
   *  It is not the only kind list: `PipelineStepConfigCodec.encodeConfig` and
   *  the protocol unions (`PipelineStepProtocol`, `PipelineAnalyzeProtocol`)
   *  match on each kind by hand — see [[PipelineStepKind.All]]. */
  val Registry: Map[String, Companion] = Map(
    RenameStep.Kind    -> RenameStep.companion,
    FilterStep.Kind    -> FilterStep.companion,
    JoinStep.Kind      -> JoinStep.companion,
    ComputeStep.Kind   -> ComputeStep.companion,
    GroupByStep.Kind   -> GroupByStep.companion,
    CastStep.Kind      -> CastStep.companion,
    SelectStep.Kind    -> SelectStep.companion,
    LimitStep.Kind     -> LimitStep.companion,
    SortStep.Kind      -> SortStep.companion,
    AggregateStep.Kind -> AggregateStep.companion,
    SplitTextStep.Kind -> SplitTextStep.companion,
    ExtractHeadingsStep.Kind -> ExtractHeadingsStep.companion,
    ChunkByTokenCountStep.Kind -> ChunkByTokenCountStep.companion,
    DateBucketStep.Kind -> DateBucketStep.companion,
    PivotStep.Kind -> PivotStep.companion,
    WindowStep.Kind -> WindowStep.companion,
    UnpivotStep.Kind -> UnpivotStep.companion,
    DedupeStep.Kind -> DedupeStep.companion,
    FillNullStep.Kind -> FillNullStep.companion,
    StringOpsStep.Kind -> StringOpsStep.companion,
    UnionStep.Kind -> UnionStep.companion,
    LookupStep.Kind -> LookupStep.companion,
    AssertStep.Kind -> AssertStep.companion,
    UpsertSourceStep.Kind -> UpsertSourceStep.companion,
    ConvertFormatStep.Kind -> ConvertFormatStep.companion,
    AnalyzeWithAiStep.Kind -> AnalyzeWithAiStep.companion,
    GenerateTextStep.Kind -> GenerateTextStep.companion
  )

  /** HEL-1417: the strict write-path config problem for `kind`'s raw config, or `None` when the
   *  config is acceptable OR the kind is unregistered / has not opted in (callers handle an
   *  unknown kind separately). The one shared lookup behind every `validateRawConfig` call site. */
  def rawConfigProblem(kind: String, raw: String): Option[String] =
    companionFor(kind).toOption.flatMap(c => c.validateRawConfig(raw).orElse(c.writeConfigProblem(raw)))

  /** Look up a kind's companion, or `Left` with a descriptive error. */
  def companionFor(kind: String): Either[String, Companion] =
    Registry.get(kind) match {
      case Some(c) => Right(c)
      case None =>
        Left(
          s"Unknown step op: '$kind'. Valid values: ${Registry.keySet.toSeq.sorted.mkString(", ")}"
        )
    }
}

/** The pipeline step discriminator strings. Constants here are exported by
 *  each step file (as `<Kind>Step.Kind`); [[All]] is derived from the
 *  registry so this allow-list cannot drift from the registered kinds. It is
 *  not the only list: the sites described on [[All]] enumerate kinds by hand. */
object PipelineStepKind {
  val Rename: String    = RenameStep.Kind
  val Filter: String    = FilterStep.Kind
  val Join: String      = JoinStep.Kind
  val Compute: String   = ComputeStep.Kind
  val GroupBy: String   = GroupByStep.Kind
  val Cast: String      = CastStep.Kind
  val Select: String    = SelectStep.Kind
  val Limit: String     = LimitStep.Kind
  val Sort: String      = SortStep.Kind
  val Aggregate: String = AggregateStep.Kind
  val SplitText: String = SplitTextStep.Kind
  val ExtractHeadings: String = ExtractHeadingsStep.Kind
  val ChunkByTokenCount: String = ChunkByTokenCountStep.Kind
  val DateBucket: String = DateBucketStep.Kind
  val Pivot: String      = PivotStep.Kind
  val Window: String     = WindowStep.Kind
  val Unpivot: String    = UnpivotStep.Kind
  val Dedupe: String     = DedupeStep.Kind
  val FillNull: String   = FillNullStep.Kind
  val StringOps: String  = StringOpsStep.Kind
  val Union: String      = UnionStep.Kind
  val Lookup: String     = LookupStep.Kind
  val Assert: String     = AssertStep.Kind
  val UpsertSource: String = UpsertSourceStep.Kind
  val ConvertFormat: String = ConvertFormatStep.Kind
  val AnalyzeWithAi: String = AnalyzeWithAiStep.Kind
  val GenerateText: String = GenerateTextStep.Kind

  /** Registry-derived allow-list: the source of truth for [[parseKind]] and
   *  for the `PipelineStepKind.All.contains` step-type checks in
   *  `PipelineService` and `PipelineProposalService` (these replaced the old
   *  hand-kept `AllowedOps` set). Adding a kind also requires hand-enumerating
   *  further sites, e.g.:
   *   - protocol / codec: `PipelineStepConfigCodec.encodeConfig`,
   *     `PipelineStepProtocol`, `PipelineAnalyzeProtocol`, and
   *     `PipelineServiceSupport.toAnalyzeStepResponse`;
   *   - engine (apply/infer parity: a kind's `evaluate` in its step file and
   *     its schema inference must read the same config shape):
   *     `StepSchemaInference` and the `*SchemaInference` objects it dispatches
   *     to, `AnalyzeSchemaWarnings`, `StepConfigValidation`,
   *     `PipelineCostEstimator`;
   *   - persistence / services: `PipelineStepRepository`'s row mapping,
   *     `PatchSetPreviewProjectionSteps`, `PipelineStepCatalogService`, and
   *     the type aliases in the `com.helio.domain` package object;
   *   - the `pipeline_steps_op_check` CHECK constraint, via a migration that
   *     drops and re-adds it (latest: V107);
   *   - frontend `features/pipelines`: `types/pipelineStep.ts`,
   *     `state/stepNarrowing.ts`, `hooks/useStepCardState.ts`, the
   *     `ui/StepOpEditor.tsx` dispatch that `StepCard` renders, and a
   *     `ui/stepConfigs/<Op>Config.tsx` component;
   *   - helio-mcp tool descriptions (`src/tools/write.ts`, `src/tools/read.ts`).
   *  That list is a dated snapshot (2026-10-09): re-derive from the tree, e.g.
   *  `git grep -l -i datebucket -- backend/src/main frontend/src helio-mcp/src ':!*.test.*'`
   *  (it lists candidates, including callers such as shapes; it is not a
   *  completeness check). Registry-driven tests catch some missed sites at
   *  test time: `PipelineStepSpec` (pins this set to a literal list),
   *  `PipelineStepRepositorySpec` (inserts and decodes a row of every kind,
   *  so the CHECK constraint and row mapping), `PipelineAnalyzeServiceGroupByCoverageSpec`
   *  (an `inferOutputSchema` branch per kind), `PipelineCostEstimatorSpec`,
   *  `PipelineStepCatalogServiceSpec`, `PipelineStepSecondSourceGuardSpec`,
   *  `PatchSetPreviewProjectionStepsRegistryGuardSpec` (a patch-set preview projection arm per kind),
   *  and the frontend `stepNarrowing.test.ts` (a `STEP_ICONS` entry per
   *  authorable kind). Re-derive that list with
   *  `git grep -l 'PipelineStep.Registry\|PipelineStepKind.All' -- backend/src/test frontend/src helio-mcp/src`.
   *  A site none of them exercises (e.g. the helio-mcp tool descriptions)
   *  is checked by nothing. */
  def All: Set[String] = PipelineStep.Registry.keySet

  /** HEL-1639 D3/D4: the kinds an assistant (or any proposal author) may name -- every registered kind whose
   *  companion is `authorable` (excludes the legacy `groupby`). Derived from the registry, never a second list. */
  def Authorable: Set[String] = PipelineStep.Registry.collect { case (kind, c) if c.authorable => kind }.toSet

  def parseKind(s: String): Either[String, String] =
    if (All.contains(s)) Right(s)
    else Left(s"Unknown step op: '$s'. Valid values: ${All.toSeq.sorted.mkString(", ")}")
}

