package com.helio.domain.model

import com.helio.domain.engine.SchemaField

// HEL-1983: the rest of this package's top-level domain types live in sibling files (`UserAndTokenModels`,
// `DashboardModels`, `RestApiAuthModels`, `SourceSchemaModels`, `AccessModels`, `PipelineOutputModels`,
// `AlertModels`, `AgentAndAuditModels`). `PanelType`, `DataFieldType` and `OutputKind` stay HERE, in this order,
// because the schema-drift scripts and the frontend/helio-mcp drift guards read this file as text.

/** HEL-904 task 3.6 (collapse complete): the nine pre-existing values plus
 *  `Output` (cycle 15's additive increment) are collapsed to the final
 *  5-value set design.md specifies (`output | text | markdown | image |
 *  divider`). `Metric`/`Chart`/`Table`/`Collection`/`Timeline` are removed
 *  outright — everything they used to carry now lives on the `Output`
 *  (`outputs.config`, `OutputRepository`), not on a panel placement. Their
 *  bound `*Panel.scala` case classes (`MetricPanel`/`ChartPanel`/
 *  `TablePanel`/`CollectionPanel`/`TimelinePanel`) are deleted in the same
 *  commit, along with `PanelBindingSpec` (superseded by `OutputBindingSpec`,
 *  keyed by `OutputKind` — added additively in this same task). See
 *  execution-progress.md cycles 14/15 for the sizing history that led here. */
sealed trait PanelType
object PanelType {
  case object Text     extends PanelType
  case object Markdown extends PanelType
  case object Image    extends PanelType
  case object Divider  extends PanelType
  case object Output   extends PanelType
  case object Form     extends PanelType
  case object Group    extends PanelType

  // HEL-904: was `Output` from the 5-value collapse commit — a genuine bug
  // (not a design decision), since `OutputPanelConfig` REQUIRES a non-empty
  // `outputId` (unlike the old default `Metric`, which tolerated an empty
  // config) — an ordinary `POST /api/panels` with no `type` at all now 400s
  // instead of creating a plain panel. `Divider` is the only kind that is
  // both content-only (no data binding ever required) and always
  // config-valid empty, matching this ticket's own established convention
  // for "no binding needed" fallbacks elsewhere (e.g.
  // `ProposalPanelSupport.buildDataConfig`'s empty-config panels).
  val Default: PanelType = Divider

  def fromString(s: String): Either[String, PanelType] = s match {
    case "text"     => Right(Text)
    case "markdown" => Right(Markdown)
    case "image"    => Right(Image)
    case "divider"  => Right(Divider)
    case "output"   => Right(Output)
    case "form"     => Right(Form)
    case "group"    => Right(Group)
    case other      => Left("Unknown panel type. Valid values: text, markdown, image, divider, output, form, group")
  }

  def asString(t: PanelType): String = t match {
    case Text     => "text"
    case Markdown => "markdown"
    case Image    => "image"
    case Divider  => "divider"
    case Output   => "output"
    case Form     => "form"
    case Group    => "group"
  }
}

/** Account standing (HEL-703, design.md D1) -- gates access to `AssistantConversationRoutes` via
 *  `ChatAccessService`. `free` (the default for every new signup) is denied all chat endpoints;
 *  `beta` is capped per UTC day; `owner` is unlimited. Persisted as `TEXT` + `CHECK` (V88), not a
 *  Postgres enum -- see V88's own migration comment for why.
 *
 *  Declared AFTER `PanelType` deliberately: `scripts/check-schema-drift.mjs`'s panel-type-enum
 *  parity guard locates its canonical set via a literal-string search for the first
 *  `def fromString(s: String)` occurrence in this file, assumed to be `PanelType.fromString`'s.
 *  A `fromString`/`asString` pair declared earlier in the file collides with that assumption (hit
 *  live in this ticket -- every other fromString-bearing enum below already follows this same
 *  after-PanelType convention for the same reason). */
sealed trait UserTier
object UserTier {
  case object Free  extends UserTier
  case object Beta  extends UserTier
  case object Owner extends UserTier

  def fromString(s: String): Either[String, UserTier] = s match {
    case "free"  => Right(Free)
    case "beta"  => Right(Beta)
    case "owner" => Right(Owner)
    case other   => Left(s"Unknown tier: '$other'. Valid values: free, beta, owner")
  }

  def asString(t: UserTier): String = t match {
    case Free  => "free"
    case Beta  => "beta"
    case Owner => "owner"
  }
}

/** Classifies `DataFieldType` variants into two families: `Structured`
 *  (existing scalar types) and `Content` (large text / binary reference
 *  types added for the v1.4 Unstructured Data release, HEL-217). A
 *  classifier over the single `DataFieldType` hierarchy rather than a
 *  parallel ADT, so existing callers keyed off `DataFieldType` (schema
 *  inference, wire serialization) don't need a union type. */
sealed trait FieldTypeCategory
object FieldTypeCategory {
  case object Structured extends FieldTypeCategory
  case object Content    extends FieldTypeCategory
}

sealed trait DataFieldType
object DataFieldType {
  case object StringType    extends DataFieldType
  case object IntegerType   extends DataFieldType
  case object FloatType     extends DataFieldType
  case object BooleanType   extends DataFieldType
  case object TimestampType extends DataFieldType
  // Content field types (HEL-217): distinct from the structured scalars
  // above. `StringBodyType` carries a plain JSON string (e.g. extracted
  // document text); `BinaryRefType` carries a small JSON object referencing
  // a binary stored via the uploads `FileSystem` abstraction — see
  // `BinaryRef` and `BinaryRefRepository` for the durable metadata index.
  case object StringBodyType extends DataFieldType
  case object BinaryRefType  extends DataFieldType

  def asString(t: DataFieldType): String = t match {
    case StringType     => "string"
    case IntegerType    => "integer"
    case FloatType      => "float"
    case BooleanType    => "boolean"
    case TimestampType  => "timestamp"
    case StringBodyType => "string-body"
    case BinaryRefType  => "binary-ref"
  }

  /** HEL-906 cycle 4 (evaluation-3.md CR2): normalizes known non-canonical synonyms a
   *  caller-supplied `type` string may carry (`"number"`/`"double"` -> `"float"`, `"long"` ->
   *  `"integer"`, `"date"` -> `"timestamp"`) to the canonical wire value BEFORE it lands in a
   *  `SchemaField` -- every call site that persists or projects a caller-supplied field-type
   *  string (`DataSourceService.createStatic`'s inline column types, `PipelineService`'s inline
   *  static-source dry-analyze path, `ColumnSchemaInference.inferCompute`'s fallback/
   *  `inferCast`'s `casts` map/`inferAggregate`'s `groupBy`) MUST route through this before
   *  constructing a `SchemaField`, or a caller-chosen non-canonical synonym silently vanishes
   *  from `DataFieldType.fromString`-gated surfaces (`capabilities`' `columns`, this whole class
   *  of HEL-895/638/906 bugs). Any other string (including an already-canonical one, or a
   *  genuinely unrecognized one) passes through unchanged -- this is normalization of known
   *  synonyms, not full validation; `fromString` below is still the source of truth for what
   *  counts as canonical. */
  def canonicalizeLegacy(raw: String): String = raw match {
    case "number" | "double" => "float"
    case "long"               => "integer"
    case "date"               => "timestamp"
    case other                => other
  }

  /** HEL-906 cycle 5 (coordinator ruling, AC-3 "boundary validation"): the actual validating
   *  entry point every ROUTE-reachable, caller-supplied column-`type` string must go through --
   *  `canonicalizeLegacy` above only NORMALIZES known synonyms, it never rejects anything
   *  (`case other => other` is a passthrough, not a validator), which is exactly the gap this
   *  closes. Canonicalizes known synonyms first, then validates the result against
   *  `fromString` -- `Right` carries the canonical string ready for a `SchemaField`; `Left`
   *  carries a message naming every valid type, for a route to turn into a 400. Callers:
   *  `DataSourceService.createStatic` (inline static-source columns) and
   *  `ColumnSchemaInference.inferAggregate` (`groupBy` entries) -- the two caller-supplied
   *  column-`type` boundaries named in the ruling. */
  def validateAndCanonicalize(raw: String): Either[String, String] = {
    val canonicalized = canonicalizeLegacy(raw)
    fromString(canonicalized) match {
      case Some(_) => Right(canonicalized)
      case None    => Left(s"Invalid column type '$raw'. Valid types: ${CanonicalWireValues.mkString(", ")}")
    }
  }

  /** HEL-906 cycle 5 (AC-3): the seven canonical wire values, in `asString` order -- the ONE
   *  place both the `SchemaFieldStructuralGuardSpec`/`SchemaField` `require` error message and
   *  every `enum` in `schemas/` that lists column types should ultimately derive from, so a
   *  future eighth `DataFieldType` case can't silently drift one of them out of sync with the
   *  other two. */
  val CanonicalWireValues: Vector[String] =
    Vector(StringType, IntegerType, FloatType, BooleanType, TimestampType, StringBodyType, BinaryRefType).map(asString)

  /** Reverse of `asString`. Returns `None` for any string that isn't one of
   *  the 7 canonical wire values. */
  def fromString(s: String): Option[DataFieldType] = s match {
    case "string"      => Some(StringType)
    case "integer"     => Some(IntegerType)
    case "float"       => Some(FloatType)
    case "boolean"     => Some(BooleanType)
    case "timestamp"   => Some(TimestampType)
    case "string-body" => Some(StringBodyType)
    case "binary-ref"  => Some(BinaryRefType)
    case _             => None
  }

  def category(t: DataFieldType): FieldTypeCategory = t match {
    case StringType | IntegerType | FloatType | BooleanType | TimestampType =>
      FieldTypeCategory.Structured
    case StringBodyType | BinaryRefType =>
      FieldTypeCategory.Content
  }
}

/** The shape an Output's bound data takes — mirrors the `Severity`/
 *  `Comparator` enum pattern used elsewhere in this file. */
sealed trait OutputKind
object OutputKind {
  case object Table      extends OutputKind
  case object Metric     extends OutputKind
  case object Chart      extends OutputKind
  case object Collection extends OutputKind
  case object Timeline   extends OutputKind
  case object Markdown   extends OutputKind
  /** HEL-1740: narrative Output (HEL-921); config only, no rendering yet. */
  case object Insight    extends OutputKind

  /** Canonical kind set; the drift specs compare every enumeration site against it. */
  val all: Vector[OutputKind] = Vector(Table, Metric, Chart, Collection, Timeline, Markdown, Insight)

  /** HEL-904 task 3.6 correction: ticket.md line 42 / design.md line 76 both
   *  specify the six Phase-1 Output kinds as `metric, chart, table,
   *  collection, timeline, markdown` — the additive task-1.1 version of this
   *  enum shipped with only three (`table`/`metric`/`time_series`), a
   *  mismatch caught while implementing `OutputBindingSpec` (which must be
   *  keyed by the real kind set to carry over `PanelBindingSpec`'s five
   *  data-bindable slot specs + the new markdown kind). Fixed inline here
   *  (ordinary implementation bug, not a design question) rather than left
   *  for a later cycle to trip over again. */
  def fromString(s: String): Either[String, OutputKind] = s match {
    case "table"      => Right(Table)
    case "metric"     => Right(Metric)
    case "chart"      => Right(Chart)
    case "collection" => Right(Collection)
    case "timeline"   => Right(Timeline)
    case "markdown"   => Right(Markdown)
    case "insight"    => Right(Insight)
    case other        =>
      Left(s"Unknown output kind: '$other'. Valid values: table, metric, chart, collection, timeline, markdown, insight")
  }

  def asString(k: OutputKind): String = k match {
    case Table      => "table"
    case Metric     => "metric"
    case Chart      => "chart"
    case Collection => "collection"
    case Timeline   => "timeline"
    case Markdown   => "markdown"
    case Insight    => "insight"
  }
}

