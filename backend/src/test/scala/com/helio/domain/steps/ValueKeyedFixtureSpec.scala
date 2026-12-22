package com.helio.domain.steps

import com.helio.domain.engine.{CsvRowParser, PipelineRowJson}
import com.helio.domain.model.{PipelineExecutionContext, PipelineId, PipelineStepId}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Try

/** HEL-2222 task 3.2: each changed step over the bundled persona template CSVs (the rows the production CSV parser reads), as text and with its numeric-looking
 *  cells as numbers, grouped or keyed by every column and every pair of columns: the JSON of the output is byte for byte the JSON of today's implementation
 *  ([[OldValueKeyedSteps]]), row order and field order included. */
class ValueKeyedFixtureSpec extends AnyWordSpec with Matchers {
  private type Row = Map[String, Any]
  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val now                           = Instant.now()

  private def bytesOf(name: String): Array[Byte] = {
    val stream = getClass.getResourceAsStream(s"/templates/$name.csv")
    try stream.readAllBytes()
    finally stream.close()
  }

  private def template(name: String): Vector[Row] = CsvRowParser.loadCsvRowsFromBytes(bytesOf(name)).toVector

  /** The column names in file order (the last one is a number in every template). */
  private def header(name: String): Vector[String] = new String(bytesOf(name), "UTF-8").linesIterator.next().split(',').toVector

  /** The same rows with every cell that reads as a number turned into a `Long` or a `Double`. */
  private def typed(rows: Vector[Row]): Vector[Row] =
    rows.map(_.map { case (k, v) =>
      val n: Any = v match {
        case s: String => Try(s.toLong: Any).orElse(Try(s.toDouble: Any)).getOrElse(s)
        case other     => other
      }
      k -> n
    })

  /** The JSON of every row, and, because a JSON object built from a map of more than four fields loses the order of the row's own fields, each row's fields in
   *  the order the row iterates them. */
  private def json(rows: Seq[Row]): String =
    rows.map(r => JsObject(PipelineRowJson.rowToJsMap(r)).compactPrint).mkString("\n") + "\n" + ValueDiffGen.showRows(rows)

  private def ctx(lane: Seq[Row]): PipelineExecutionContext =
    PipelineExecutionContext(
      dataSourceRepo = new DataSourceRepository(null)(ec),
      loadSource     = _ => Future.failed(new IllegalStateException("unused")),
      resolveLane    = id => if (id == "r") Some(lane) else None
    )

  private def compareAll(rows: Vector[Row], columns: Vector[String]): Int = {
    val last   = columns.last
    var checks = 0
    def same(label: String, old: => Seq[Row], now: => Seq[Row]): Unit = {
      withClue(s"$label: ")(json(now) shouldBe json(old))
      checks += 1
    }
    val keySets = columns.map(Vector(_)) ++ columns.combinations(2).map(_.toVector)
    keySets.foreach { keys =>
      val label = keys.mkString("+")
      val agg   = AggregateConfig(keys.map(AggregateField(_, "string")), Vector(Aggregation("s", "sum", last), Aggregation("c", "count", last), Aggregation("d", "count_distinct", columns.head)))
      same(s"aggregate $label", OldValueKeyedSteps.aggregate(rows, agg), AggregateStep(rows, agg))
      val gb = GroupByConfig(keys, last, "sum")
      same(s"groupby $label", OldValueKeyedSteps.groupBy(rows, gb), GroupByStep(rows, gb))
      val pv = PivotConfig(keys, columns(1), last, "sum")
      same(s"pivot $label", OldValueKeyedSteps.pivot(rows, pv), PivotStep(rows, pv))
      Seq("first", "last").foreach { keep =>
        val dd = DedupeConfig(keys, keep)
        same(s"dedupe $keep $label", OldValueKeyedSteps.dedupe(rows, dd), DedupeStep(rows, dd))
      }
      val w = WindowConfig(keys, Vector(SortKey(last, "asc")), "row_number", None, "n", None)
      same(s"window $label", OldValueKeyedSteps.windowRowNumber(rows, keys, last, "n"), WindowStep(rows, w))
    }
    columns.foreach { c =>
      val holed = rows.zipWithIndex.map { case (r, i) => if (i % 7 == 0) r + (c -> null) else r }
      same(s"fillnull mode $c", OldValueKeyedSteps.fillMode(holed, c), FillNullStep(holed, FillNullConfig(Vector(c), "mode", None)))
      val unique = AssertStep.evaluateRules(rows, Vector(AssertRule("unique", Some(c), JsObject(), "error"))).head
      unique.observed shouldBe Some(s"${OldValueKeyedSteps.duplicateCount(rows, c)} duplicate value(s)")
      checks += 1
      val right   = rows.take(40).map(_ + ("w" -> "r"))
      val mapping = JoinColumnNaming.resolve(rows.flatMap(_.keys), right.flatMap(_.keys), c)
      val merge   = (l: Row, r: Row) => l ++ JoinColumnNaming.renameRightRow(r, mapping)
      Seq("inner", "left").foreach { jt =>
        val step = JoinStep(PipelineStepId("j"), PipelineId("p"), 0, JoinConfig(SecondaryInput.Lane("r"), c, jt), now, now)
        same(s"join $jt $c", OldValueKeyedSteps.join(rows, right, c, jt == "inner", merge), Await.result(step.evaluate(rows, ctx(right)), 1.minute))
      }
    }
    checks
  }

  Seq("finance", "founder", "ops", "streamer").foreach { name =>
    s"the $name template" should {
      "give the same JSON from every changed step, as text and as typed cells" in {
        val rows = template(name)
        rows.size should be > 40
        val columns = header(name)
        val checks  = compareAll(rows, columns) + compareAll(typed(rows), columns)
        checks should be > 100
      }
    }
  }
}
