package com.helio.domain.steps

import com.helio.domain.model.{PipelineExecutionContext, PipelineId, PipelineStep, PipelineStepId, StepGroup}
import com.helio.domain.engine.PipelineRowJson
import com.helio.domain.engine.RequestNameLimits
import com.helio.domain.engine.TimestampParsing
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** Typed config for the `cast` step. The map's keys are field names; the
 *  values are target type names (see [[CastStep.SupportedTargets]]). Fields
 *  not in the map pass through unchanged. */
final case class CastConfig(casts: Map[String, String])

object CastConfig {
  // HEL-2221: the casts' keys are caller-chosen; this format reads and writes them without a hashed map when more than 8 share a hash code (same JSON and
  // missing-member error as `jsonFormat1`, which could not be given a map format here without an ambiguity against spray's `mapFormat`).
  implicit val format: RootJsonFormat[CastConfig] = new RootJsonFormat[CastConfig] {
    def write(c: CastConfig): JsValue = JsObject("casts" -> RequestNameLimits.writeStringMap(c.casts))
    def read(json: JsValue): CastConfig =
      json.asJsObject.fields.get("casts").map(v => CastConfig(RequestNameLimits.readStringMap(v)))
        .getOrElse(deserializationError("Object is missing required member 'casts'"))
  }

  def decode(raw: String): CastConfig = {
    val obj   = StepCodecUtil.asObject(raw)
    val casts = StepCodecUtil.stringMap(obj, "casts", CastStep.CastsShape)
    CastConfig(casts)
  }
}

/** Cast step — converts each listed field's value to the named target type.
 *  Conversion failures yield `null` for that field on that row (parity with
 *  the pre-CS2c-3a engine; `null` is preferable to a hard fail because cast
 *  steps frequently sit upstream of filter / aggregate steps that already
 *  tolerate nulls). */
final case class CastStep(
    id: PipelineStepId,
    pipelineId: PipelineId,
    position: Int,
    config: CastConfig,
    createdAt: Instant,
    updatedAt: Instant,
    parentStepId: Option[PipelineStepId] = None,
    enabled: Boolean = true
) extends PipelineStep {
  val kind: String = CastStep.Kind

  def configValue: Any = config

  def evaluate(rows: Seq[Map[String, Any]], ctx: PipelineExecutionContext)(implicit
      ec: ExecutionContext
  ): Future[Seq[Map[String, Any]]] =
    Future.successful(CastStep.apply(rows, config, ctx.stringBudget))
}

object CastStep {
  val Kind: String = "cast"

  /** HEL-860's per-key shape wording for `casts`, shared by the write-path
   *  validator and the strict decoder so one edit changes both. */
  val CastsShape: String = "field name to type name"

  def apply(rows: Seq[PipelineRowJson.Row], cfg: CastConfig): Seq[PipelineRowJson.Row] = apply(rows, cfg, None)

  /** `budget` is the draft preview's cap on the text this step creates (HEL-1630, owner ruling C8); `None` for every run and the
   *  saved preview. Only a cast that builds a NEW string is charged: a String cast to "string" is the same object. */
  def apply(rows: Seq[PipelineRowJson.Row], cfg: CastConfig, budget: Option[StringBudget]): Seq[PipelineRowJson.Row] = {
    val casts = cfg.casts
    rows.map { row =>
      casts.foldLeft(row) { case (r, (field, targetType)) =>
        val rawValue = r.getOrElse(field, null)
        val cast     = castValue(rawValue, targetType)
        if (!rawValue.isInstanceOf[String]) budget.foreach(_.chargeValue(cast))
        r + (field -> cast)
      }
    }
  }

  /** The cast targets the run-time can honestly produce (HEL-1436 D1). The write validator, `castValue`
   *  and the analyze-warning trust set all derive from this one list. */
  val SupportedTargets: Vector[String] =
    Vector("string", "integer", "long", "float", "double", "number", "boolean", "date", "timestamp")

  private def castValue(v: Any, dataType: String): Any = {
    if (v == null) return null
    val str = v.toString
    dataType match {
      case "string"  => str
      case "integer" => Try(str.toInt).orElse(Try(str.toDouble.toInt)).getOrElse(null)
      case "long"    => Try(str.toLong).orElse(Try(str.toDouble.toLong)).getOrElse(null)
      // float / number project analyze's `float` (the numeric family): a 64-bit Double, like `double`
      // and like a JSON number (HEL-1436 D2).
      case "double" | "float" | "number" => Try(str.toDouble).getOrElse(null)
      case "boolean" => Try(str.toBoolean).getOrElse(null)
      // Keep exactly what the shared parser reads, so every kept value is readable by datebucket, compute
      // and the window day frames (HEL-1436 D3 aligned by HEL-1502 `widen-parser`). A kept string keeps
      // its ORIGINAL text; a non-String numeric epoch is emitted as its UTC ISO instant (`iso-instant-both`).
      case "date" | "timestamp" => castTimestamp(v, str)
      // Explicit, owner-ruled passthrough (HEL-1436 D5) for a target stored before the write
      // validator started rejecting it (`string-body`, `binary-ref`, unrecognised). The ORIGINAL
      // value is kept. Unreachable for new writes.
      case _ => v
    }
  }

  private def castTimestamp(raw: Any, str: String): Any = raw match {
    case _: String => if (TimestampParsing.parseInstant(str).isDefined) str else null
    case _         => TimestampParsing.epochInstant(raw).map(_.toString).orElse(TimestampParsing.parseInstant(raw).map(_ => str)).orNull
  }

  /** WRITE-only (HEL-1436 D4): names every unsupported target of the `casts` map. Never part of
   *  `validateRawConfig`, so analyze and the run gates keep admitting stored legacy targets. */
  private def unsupportedTargetProblem(raw: String): Option[String] =
    Try(CastConfig.decode(raw)).toOption.flatMap { cfg =>
      val bad = cfg.casts.filterNot { case (_, t) => SupportedTargets.contains(t) }.toVector.sortBy(_._1)
      if (bad.isEmpty) None
      else Some(
        "cast: unsupported target type " +
          bad.map { case (f, t) => s"'$t' for field '$f'" }.mkString(", ") +
          s". Supported: ${SupportedTargets.mkString(", ")}"
      )
    }

  val companion: PipelineStep.Companion = new PipelineStep.Companion {
    val kind: String                      = Kind
    override def group: Option[StepGroup]     = Some(StepGroup.ComputeCast)
    override def catalogDescription: String   = "Convert one or more columns to a different data type."
    def decodeConfig(raw: String): Any    = CastConfig.decode(raw)
    def encodeConfig(config: Any): String = config.asInstanceOf[CastConfig].toJson.compactPrint
    def readFromWire(json: JsValue): Any  = json.convertTo[CastConfig]
    def writeToWire(config: Any): JsValue = config.asInstanceOf[CastConfig].toJson

    // HEL-860: a mistyped `casts` (e.g. a list, or an object with non-string
    // values) must be rejected on write rather than silently decoded to
    // Map.empty (CastConfig.decode's read-path tolerance is unchanged).
    // HEL-814: `asObject` now raises for a non-object top-level config, so
    // the HEL-860 wording is attempted first and the generic strict-decode
    // message is the fallback for the cases it cannot describe.
    override def validateRawConfig(raw: String): Option[String] =
      Try(StepCodecUtil.asObject(raw)).toOption
        .flatMap(obj =>
          StepCodecUtil.requireStringMap(
            obj, "casts", Kind,
            shapeDescription = CastsShape,
            example          = "{\"casts\": {\"amount\": \"double\"}}"
          )
        )
        .orElse(strictDecodeProblem(raw))

    override def writeConfigProblem(raw: String): Option[String] = unsupportedTargetProblem(raw)
  }
}
