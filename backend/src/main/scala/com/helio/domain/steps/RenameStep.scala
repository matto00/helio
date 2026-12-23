package com.helio.domain.steps

import com.helio.domain.model.{PipelineExecutionContext, PipelineId, PipelineStep, PipelineStepId, StepGroup}
import com.helio.domain.engine.{PipelineRowJson, RequestNameLimits}
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** Typed config for the `rename` step. */
final case class RenameConfig(renames: Map[String, String])

object RenameConfig {
  // HEL-2221: the renames' keys are caller-chosen; this format reads and writes them without a hashed map when more than 8 share a hash code (same JSON and
  // missing-member error as `jsonFormat1`, which could not be given a map format here without an ambiguity against spray's `mapFormat`).
  implicit val format: RootJsonFormat[RenameConfig] = new RootJsonFormat[RenameConfig] {
    def write(c: RenameConfig): JsValue = JsObject("renames" -> RequestNameLimits.writeStringMap(c.renames))
    def read(json: JsValue): RenameConfig =
      json.asJsObject.fields.get("renames").map(v => RenameConfig(RequestNameLimits.readStringMap(v)))
        .getOrElse(deserializationError("Object is missing required member 'renames'"))
  }

  /** Tolerant decoder used at the persistence boundary — a partial config
   *  (e.g. `{}` from a legacy row) decodes to `RenameConfig(Map.empty)`. */
  def decode(raw: String): RenameConfig = {
    val obj     = StepCodecUtil.asObject(raw)
    val renames = StepCodecUtil.stringMap(obj, "renames", RenameStep.RenamesShape)
    RenameConfig(renames)
  }
}

/** Rename step — applies a `from → to` map to every row, leaving the value
 *  intact and dropping the original key. Missing source fields are silently
 *  ignored (parity with the pre-CS2c-3a engine). */
final case class RenameStep(
    id: PipelineStepId,
    pipelineId: PipelineId,
    position: Int,
    config: RenameConfig,
    createdAt: Instant,
    updatedAt: Instant,
    parentStepId: Option[PipelineStepId] = None,
    enabled: Boolean = true
) extends PipelineStep {
  val kind: String = RenameStep.Kind

  def configValue: Any = config

  def evaluate(rows: Seq[Map[String, Any]], ctx: PipelineExecutionContext)(implicit
      ec: ExecutionContext
  ): Future[Seq[Map[String, Any]]] =
    Future.successful(RenameStep.apply(rows, config))
}

object RenameStep {
  val Kind: String = "rename"

  /** HEL-860's per-key shape wording for `renames`. Deliberately NOT shared
   *  with `cast`'s: both are `Map[String, String]` at the type level but mean
   *  entirely different things, and one shared string is actively wrong for
   *  one of them. */
  val RenamesShape: String = "from-field-name to to-field-name"

  /** Pure transformation logic — extracted so non-engine callers (tests,
   *  spark submitter) can exercise it without spinning up an
   *  [[PipelineExecutionContext]]. */
  def apply(rows: Seq[PipelineRowJson.Row], cfg: RenameConfig): Seq[PipelineRowJson.Row] = {
    val renames = cfg.renames
    rows.map { row =>
      renames.foldLeft(row) { case (r, (from, to)) =>
        if (r.contains(from)) (r - from) + (to -> r(from)) else r
      }
    }
  }

  val companion: PipelineStep.Companion = new PipelineStep.Companion {
    val kind: String                          = Kind
    override def group: Option[StepGroup]     = Some(StepGroup.FilterShape)
    override def catalogDescription: String   = "Rename one or more columns."
    def decodeConfig(raw: String): Any        = RenameConfig.decode(raw)
    def encodeConfig(config: Any): String     = config.asInstanceOf[RenameConfig].toJson.compactPrint
    def readFromWire(json: JsValue): Any      = json.convertTo[RenameConfig]
    def writeToWire(config: Any): JsValue     = config.asInstanceOf[RenameConfig].toJson

    // HEL-860: a mistyped `renames` (e.g. a list, or an object with
    // non-string values) must be rejected on write rather than silently
    // decoded to Map.empty (RenameConfig.decode's read-path tolerance is
    // unchanged).
    // HEL-814: see CastStep's companion for why this is guarded.
    override def validateRawConfig(raw: String): Option[String] =
      Try(StepCodecUtil.asObject(raw)).toOption
        .flatMap(obj =>
          StepCodecUtil.requireStringMap(
            obj, "renames", Kind,
            shapeDescription = RenamesShape,
            example          = "{\"renames\": {\"amount\": \"total_amount\"}}"
          )
        )
        .orElse(strictDecodeProblem(raw))
  }
}
