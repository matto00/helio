package com.helio.domain.steps

import com.helio.domain.model.{PipelineExecutionContext, PipelineId, PipelineStep, PipelineStepId, StepGroup}
import com.helio.domain.engine.PipelineRowJson
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}

/** Typed config for the `join` step.
 *
 *  HEL-911 (design.md Decisions 1/1a): `rightDataSourceId: String` is replaced by the
 *  discriminated [[SecondaryInput]] -- `Source(dataSourceId)` (today's behaviour) or
 *  `Lane(stepId)` (rejoin a sibling lane). No legacy read path. */
final case class JoinConfig(secondaryInput: SecondaryInput, joinKey: String, joinType: String)

object JoinConfig {
  implicit val format: RootJsonFormat[JoinConfig] = jsonFormat3(JoinConfig.apply)

  /** Tolerant decoder — missing keys default to `SecondaryInput.Default` + inner. Legacy
   *  flat `rightDataSourceId` PRESENT is a hard named error (Decision 1a). */
  def decode(raw: String): JoinConfig = {
    val obj = StepCodecUtil.asObject(raw)
    val si  = SecondaryInput.decodeStrict(obj, "rightDataSourceId")
    val key = StepCodecUtil.str(obj, "joinKey", "")
    val jt  = StepCodecUtil.str(obj, "joinType", "inner")
    JoinConfig(si, key, jt)
  }
}

/** Join step — the one async / repo-touching step in the engine. Resolves the second
 *  input's rows -- either a `DataSource` (`kind: "source"`) or another lane's
 *  already-evaluated frame (`kind: "lane"`, HEL-911, via `ctx.resolveLane`, no
 *  re-evaluation) -- then joins with the left-side rows on `joinKey`. Supports `inner`
 *  and `left` join types; any other value raises at execute time.
 *
 *  HEL-1236: a right-side column whose name collides with a left column is renamed
 *  `right_<name>` (see [[JoinColumnNaming]]) -- the left value is never overwritten. */
final case class JoinStep(
    id: PipelineStepId,
    pipelineId: PipelineId,
    position: Int,
    config: JoinConfig,
    createdAt: Instant,
    updatedAt: Instant,
    parentStepId: Option[PipelineStepId] = None,
    enabled: Boolean = true
) extends PipelineStep {
  val kind: String = JoinStep.Kind

  def configValue: Any = config

  def evaluate(rows: Seq[Map[String, Any]], ctx: PipelineExecutionContext)(implicit
      ec: ExecutionContext
  ): Future[Seq[Map[String, Any]]] = {
    val joinKey  = config.joinKey
    val joinType = config.joinType

    def apply(rightRows: Seq[Map[String, Any]]): Seq[Map[String, Any]] = {
      val rightIndex = ValueGroups(rightRows)(_.getOrElse(joinKey, null))
      // HEL-1236: ONE mapping for the whole evaluation (never per row), from the union of the
      // column names the left and right rows actually carry, so every merged row is renamed
      // identically and no right value overwrites a left value.
      val mapping = JoinColumnNaming.resolve(rows.flatMap(_.keys), rightRows.flatMap(_.keys), joinKey)
      def merge(leftRow: Map[String, Any], rightRow: Map[String, Any]): Map[String, Any] =
        leftRow ++ JoinColumnNaming.renameRightRow(rightRow, mapping)
      val normalizedType = joinType.toLowerCase
      if (!JoinStep.SupportedJoinTypes.contains(normalizedType))
        throw new StepConfigError(
          "Unsupported join type: " + normalizedType + ". Supported: " + JoinStep.SupportedJoinTypes.mkString(", ")
        )
      ctx.maxNodeRows.foreach(max => checkOutputSize(rows, rightIndex, normalizedType, max, ctx.limitLabel))
      def matchesOf(leftRow: Map[String, Any]): Seq[PipelineRowJson.Row] = {
        val group = rightIndex.get(leftRow.getOrElse(joinKey, null))
        if (group == null) Seq.empty else group.rows
      }
      normalizedType match {
        case "inner" =>
          rows.flatMap { leftRow =>
            val matches = matchesOf(leftRow)
            matches.map(rightRow => merge(leftRow, rightRow))
          }
        case "left" =>
          rows.flatMap { leftRow =>
            val matches = matchesOf(leftRow)
            if (matches.isEmpty) Seq(leftRow)
            else matches.map(rightRow => merge(leftRow, rightRow))
          }
      }
    }

    /** The merged size is known from the right index alone, so a fan-out past `max` is refused before any pair is merged. */
    def checkOutputSize(left: Seq[Map[String, Any]], index: ValueGroups[PipelineRowJson.Row], joinKind: String, max: Int, label: LimitLabel): Unit = {
      var total = 0L
      val it    = left.iterator
      while (it.hasNext) {
        val group   = index.get(it.next().getOrElse(joinKey, null))
        val matches = if (group == null) 0 else group.count
        total += (if (joinKind == "left") math.max(matches, 1) else matches)
        if (total > max) throw RowBudget.exceeded(JoinStep.Kind, max, label)
      }
    }

    config.secondaryInput match {
      case SecondaryInput.Lane(stepId) =>
        ctx.resolveLane(stepId) match {
          case Some(rightRows) => Future.successful(apply(rightRows))
          case None =>
            Future.failed(new IllegalArgumentException("Lane reference not found for join: " + stepId))
        }
      case SecondaryInput.Source(rightDsId) =>
        // Privileged: the pipeline ACL is the gate; JoinStep resolves the right-side
        // source (which may belong to a different user per design.md Q1 spinoff).
        ctx.secondaryRows(rightDsId, "join").map(apply)
    }
  }
}

object JoinStep {
  val Kind: String = "join"

  // HEL-859 (design.md Decisions 5/3.4a): single source of truth driving both
  // the runtime `match` above and the analyze-time validator.
  val SupportedJoinTypes: Vector[String] = Vector("inner", "left")

  val companion: PipelineStep.Companion = new PipelineStep.Companion {
    val kind: String                      = Kind
    override def group: Option[StepGroup]     = Some(StepGroup.Combine)
    override def catalogDescription: String   = "Join rows with a second data source or lane on a matching key."
    def decodeConfig(raw: String): Any    = JoinConfig.decode(raw)
    def encodeConfig(config: Any): String = config.asInstanceOf[JoinConfig].toJson.compactPrint
    def readFromWire(json: JsValue): Any  = json.convertTo[JoinConfig]
    def writeToWire(config: Any): JsValue = config.asInstanceOf[JoinConfig].toJson

    /** HEL-814 D3. An empty `joinKey` makes both sides index on
     *  `getOrElse("", null)`, so every row keys to `null`: an inner join
     *  becomes a cross-product-by-null and a left join silently mis-matches.
     *  `secondaryInput` is NOT re-declared — `JoinStep.evaluate` already
     *  fails the run with "DataSource not found for join: " / "Lane
     *  reference not found for join: " for an unresolved second input. */
    override def requiredConfigProblems(raw: String): Vector[String] =
      StepCodecUtil.missingRequired(Kind, "joinKey" -> JoinConfig.decode(raw).joinKey)
  }
}
