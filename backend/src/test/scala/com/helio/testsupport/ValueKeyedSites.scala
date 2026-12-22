package com.helio.testsupport

import com.helio.domain.model.{PipelineExecutionContext, PipelineId, PipelineStepId}
import com.helio.domain.steps._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import spray.json.JsObject

import java.time.Instant
import java.util.LinkedHashSet
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2222: one call per step that keys a map or set by a cell value, each through the step's public entry point (`apply` or `evaluate`). A site takes the key
 *  column, one value per row (so `n` distinct values for the same-hash cases and a repeating column for the ordinary table), builds the rows the step needs
 *  and returns a number that depends on the whole result (so nothing is skipped). Shared by the red spec, the after spec and the measurement probe. */
object ValueKeyedSites {
  type Row = Map[String, Any]

  final case class Site(name: String, run: Vector[Any] => Int)

  private val ec: ExecutionContext = ExecutionContext.global
  private val now                  = Instant.now()
  private val pid                  = PipelineId("p")

  private def rowsOf(keys: Vector[Any]): Vector[Row] = keys.zipWithIndex.map { case (k, i) => Map[String, Any]("k" -> k, "x" -> i.toLong, "c" -> "a") }

  private def ctx(lane: Seq[Row]): PipelineExecutionContext =
    PipelineExecutionContext(
      dataSourceRepo = new DataSourceRepository(null)(ec),
      loadSource     = _ => Future.failed(new IllegalStateException("unused")),
      resolveLane    = id => if (id == "r") Some(lane) else None
    )

  private def await[A](f: Future[A]): A = Await.result(f, 10.minutes)

  /** The right-hand rows of a join or lookup: one per distinct key. */
  private def rightOf(keys: Vector[Any]): Vector[Row] = {
    // a java.util set, not `keys.distinct`: the harness must not itself be quadratic on same-hash values
    val distinct = new LinkedHashSet[Any]
    keys.foreach(distinct.add)
    distinct.asScala.toVector.zipWithIndex.map { case (k, i) => Map[String, Any]("k" -> k, "v" -> i.toLong) }
  }

  private def runJoin(keys: Vector[Any], joinType: String): Int = {
    val step = JoinStep(PipelineStepId("j"), pid, 0, JoinConfig(SecondaryInput.Lane("r"), "k", joinType), now, now)
    await(step.evaluate(rowsOf(keys), ctx(rightOf(keys)))(ec)).size
  }

  /** The same join under a row cap, which also runs the output-size check over the index. */
  private def runCappedJoin(keys: Vector[Any]): Int = {
    val step = JoinStep(PipelineStepId("j"), pid, 0, JoinConfig(SecondaryInput.Lane("r"), "k", "inner"), now, now)
    await(step.evaluate(rowsOf(keys), ctx(rightOf(keys)).copy(maxNodeRows = Some(Int.MaxValue)))(ec)).size
  }

  private def runLookup(keys: Vector[Any]): Int = {
    val step = LookupStep(PipelineStepId("l"), pid, 0, LookupConfig(SecondaryInput.Lane("r"), "k", "k", Vector("v")), now, now)
    await(step.evaluate(rowsOf(keys), ctx(rightOf(keys)))(ec)).count(_.get("v").contains(0L)) + 1
  }

  val sites: Vector[Site] = Vector(
    Site("aggregate group by", keys => AggregateStep(rowsOf(keys), AggregateConfig(Vector(AggregateField("k", "string")), Vector(Aggregation("s", "sum", "x")))).size),
    Site("aggregate count_distinct", keys => AggregateStep(rowsOf(keys), AggregateConfig(Vector.empty, Vector(Aggregation("d", "count_distinct", "k")))).size + keys.size),
    Site("groupby", keys => GroupByStep(rowsOf(keys), GroupByConfig(Vector("k"), "x", "sum")).size),
    Site("pivot index", keys => PivotStep(rowsOf(keys), PivotConfig(Vector("k"), "c", "x", "sum")).size),
    Site("window partition", keys => WindowStep(rowsOf(keys), WindowConfig(Vector("k"), Vector(SortKey("x", "asc")), "row_number", None, "n", None)).size),
    Site("dedupe first", keys => DedupeStep(rowsOf(keys), DedupeConfig(Vector("k"), "first")).size),
    Site("dedupe last", keys => DedupeStep(rowsOf(keys), DedupeConfig(Vector("k"), "last")).size),
    // every field but the key column is the same in every row, so the whole row's hash code is the key's
    Site("dedupe whole row", keys => DedupeStep(keys.map(k => Map[String, Any]("k" -> k, "c" -> "a")), DedupeConfig(Vector.empty, "first")).size),
    Site("join inner", keys => runJoin(keys, "inner")),
    Site("join left (row cap)", keys => runCappedJoin(keys)),
    Site("lookup", keys => runLookup(keys)),
    Site(
      "fillnull mode",
      keys => FillNullStep(rowsOf(keys) :+ Map[String, Any]("k" -> null, "x" -> -1L, "c" -> "a"), FillNullConfig(Vector("k"), "mode", None)).size
    ),
    Site(
      "assert unique",
      keys => AssertStep.evaluateRules(rowsOf(keys), Vector(AssertRule("unique", Some("k"), JsObject(), "error"))).size
    )
  )

  /** `pivot` with the key column as the pivot column: its generated column names (`x_<value>`) share a hash code when the values do (design D6). */
  val pivotColumn: Site = Site("pivot column", keys => PivotStep(rowsOf(keys), PivotConfig(Vector.empty, "k", "x", "sum")).head.size)

  /** An ordinary table: `rows` rows over `groups` plain string values. */
  def ordinaryColumn(rows: Int, groups: Int): Vector[Any] = Vector.tabulate(rows)(i => f"group_value_number_${i % groups}%08d")
}
