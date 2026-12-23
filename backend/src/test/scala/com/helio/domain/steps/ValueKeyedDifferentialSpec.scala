package com.helio.domain.steps

import com.helio.domain.engine.{LinkedNameMap, SourceReadLimits}
import com.helio.domain.model.{PipelineExecutionContext, PipelineId, PipelineStepId}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.domain.steps.ValueDiffGen.{show, showRows, Draws}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json.JsObject

import java.lang.{Double => JDouble}
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Random

/** HEL-2222: every value-keyed step against today's implementation of it ([[OldValueKeyedSteps]], copied from 92412ad1e) on thousands of generated inputs:
 *  the output rows, their order and their values (and which of several `==` instances survives) are the same. The generator ([[ValueDiffGen]]) never builds a
 *  rounding or cross-hash number pair (design D3a), the one thing the new code does differently; those are pinned in [[ValueKeyedNumberPairsSpec]]. */
class ValueKeyedDifferentialSpec extends AnyWordSpec with Matchers {
  private type Row = Map[String, Any]
  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val now                           = Instant.now()
  private val pid                           = PipelineId("p")
  private val Trials                        = 600

  private def rowsFor(rng: Random, n: Int, profile: Int): Vector[Row] = {
    val keys  = new Draws(rng, profile)
    val other = new Draws(rng, rng.nextInt(ValueDiffGen.ProfileCount))
    // no row number among the fields, so that whole rows repeat and the whole-row dedupe has something to remove
    Vector.fill(n) {
      val x: Any = rng.nextInt(4) match { case 0 => null; case 1 => rng.nextInt(7).toDouble; case 2 => rng.nextInt(7); case _ => "n" }
      Map[String, Any]("k" -> keys.value, "k2" -> other.value, "v" -> keys.valueWithNulls, "x" -> x)
    }
  }

  private def ctx(lane: Seq[Row]): PipelineExecutionContext =
    PipelineExecutionContext(
      dataSourceRepo = new DataSourceRepository(null)(ec),
      loadSource     = _ => Future.failed(new IllegalStateException("unused")),
      resolveLane    = id => if (id == "r") Some(lane) else None
    )

  private def forEveryTrial(check: (Random, Vector[Row], Int) => Unit): Unit =
    for {
      profile <- 0 until ValueDiffGen.ProfileCount
      trial   <- 0 until Trials
    } {
      val rng = new Random(profile * 100003L + trial)
      val n   = Vector(0, 1, 2, 5, 20, 60, 150)(rng.nextInt(7))
      withClue(s"profile $profile trial $trial (n=$n): ")(check(rng, rowsFor(rng, n, profile), profile))
    }

  private def sameOutput(oldRows: Seq[Row], newRows: Seq[Row]): Unit = {
    newRows shouldBe oldRows
    showRows(newRows) shouldBe showRows(oldRows)
  }

  private def groupFields(rng: Random): Vector[String] = Vector(Vector("k"), Vector("k", "k2"), Vector("k2"), Vector.empty[String])(rng.nextInt(4))

  "aggregate" should {
    "give today's rows in today's order for any values" in forEveryTrial { (rng, rows, _) =>
      val cfg = AggregateConfig(
        groupFields(rng).map(AggregateField(_, "string")),
        Vector(Aggregation("s", "sum", "x"), Aggregation("c", "count", "x"), Aggregation("m", "max", "x"), Aggregation("d", "count_distinct", "v"))
      )
      sameOutput(OldValueKeyedSteps.aggregate(rows, cfg), AggregateStep(rows, cfg))
    }
  }

  "groupby" should {
    "give today's rows in today's order for any values" in forEveryTrial { (rng, rows, _) =>
      val cfg = GroupByConfig(groupFields(rng), "x", if (rng.nextBoolean()) "sum" else "count")
      sameOutput(OldValueKeyedSteps.groupBy(rows, cfg), GroupByStep(rows, cfg))
    }
  }

  "pivot" should {
    "give an empty Map, not a HashMap, when no index and no pivot value, so a column-adding step downstream builds in insertion order" in {
      val rows = Vector[Row](Map("k" -> "a", "x" -> null), Map("k" -> "b", "x" -> null))
      val out  = PivotStep(rows, PivotConfig(Vector.empty, "x", "k", "count")).head
      out shouldBe Map.empty[String, Any]
      out.getClass shouldBe OldValueKeyedSteps.pivot(rows, PivotConfig(Vector.empty, "x", "k", "count")).head.getClass
      val widened = Vector("zeta", "alpha", "mid", "beta").foldLeft(out)((row, name) => row + (name -> 1))
      widened.keys.toList shouldBe List("zeta", "alpha", "mid", "beta")
    }

    "give today's rows, columns and order for any values, except a crowded row (HEL-2234), which keeps its keys and values in insertion order" in {
      var crowdedRows = 0
      forEveryTrial { (rng, rows, _) =>
        val cfg     = PivotConfig(groupFields(rng), Vector("k", "v", "k2")(rng.nextInt(3)), "x", Vector("sum", "count", "first")(rng.nextInt(3)))
        val oldRows = OldValueKeyedSteps.pivot(rows, cfg)
        val newRows = PivotStep(rows, cfg)
        // The generated value-column names of each output row, in group order, as production computes them.
        val groups     = ValueGroups(rows)(row => cfg.index.map(name => row.getOrElse(name, null))).inGroupByOrder
        val valueNames = groups.map { g =>
          ValueGroups(g.rows.filter(_.getOrElse(cfg.column, null) != null))(_.getOrElse(cfg.column, null)).inGroupByOrder.map(p => s"${cfg.values}_${p.key}")
        }
        if (valueNames.exists(SourceReadLimits.tooManySameHash(_))) {
          // More than 8 generated names share one hash code: the same keys and values (Map equality), held in an insertion-ordered map, index fields first, then the value columns in group order.
          newRows shouldBe oldRows
          newRows.zip(oldRows).zip(valueNames).foreach { case ((n, o), names) =>
            if (SourceReadLimits.tooManySameHash(names)) {
              n shouldBe a[LinkedNameMap[_, _]]
              n.keys.toSeq shouldBe (cfg.index ++ names).distinct
              crowdedRows += 1
            } else showRows(Seq(n)) shouldBe showRows(Seq(o))
          }
        } else sameOutput(oldRows, newRows)
      }
      withClue("the crowded exemption must be exercised by at least one generated row: ")(crowdedRows should be > 0)
    }
  }

  "dedupe" should {
    "keep today's rows for any values, first or last, one key or whole rows" in forEveryTrial { (rng, rows, _) =>
      val cfg = DedupeConfig(Vector(Vector("k"), Vector("k", "k2"), Vector("v"), Vector.empty[String])(rng.nextInt(4)), if (rng.nextBoolean()) "first" else "last")
      sameOutput(OldValueKeyedSteps.dedupe(rows, cfg), DedupeStep(rows, cfg))
    }
  }

  "window" should {
    "number rows in today's partitions for any values" in forEveryTrial { (rng, rows, _) =>
      val partition = groupFields(rng)
      val cfg       = WindowConfig(partition, Vector(SortKey("x", "asc")), "row_number", None, "n", None)
      sameOutput(OldValueKeyedSteps.windowRowNumber(rows, partition, "x", "n"), WindowStep(rows, cfg))
    }
  }

  "fillnull mode" should {
    "fill with today's mode (the first of equally frequent values) for any values" in forEveryTrial { (_, rows, _) =>
      sameOutput(OldValueKeyedSteps.fillMode(rows, "v"), FillNullStep(rows, FillNullConfig(Vector("v"), "mode", None)))
    }
  }

  "assert unique" should {
    "count today's duplicates for any values" in forEveryTrial { (_, rows, _) =>
      val result = AssertStep.evaluateRules(rows, Vector(AssertRule("unique", Some("v"), JsObject(), "error"))).head
      result.observed shouldBe Some(s"${OldValueKeyedSteps.duplicateCount(rows, "v")} duplicate value(s)")
    }
  }

  private def rightRows(rng: Random, profile: Int): Vector[Row] = {
    val keys = new Draws(rng, profile)
    Vector.tabulate(rng.nextInt(40))(i => Map[String, Any]("k" -> keys.value, "w" -> i, "x" -> s"r$i"))
  }

  "join" should {
    "match today's right rows, in today's order, for any values" in forEveryTrial { (rng, rows, profile) =>
      val right   = rightRows(rng, profile)
      val inner   = rng.nextBoolean()
      val mapping = JoinColumnNaming.resolve(rows.flatMap(_.keys), right.flatMap(_.keys), "k")
      val merge   = (l: Row, r: Row) => l ++ JoinColumnNaming.renameRightRow(r, mapping)
      val step    = JoinStep(PipelineStepId("j"), pid, 0, JoinConfig(SecondaryInput.Lane("r"), "k", if (inner) "inner" else "left"), now, now)
      val result  = Await.result(step.evaluate(rows, ctx(right)), 1.minute)
      sameOutput(OldValueKeyedSteps.join(rows, right, "k", inner, merge), result)
    }
  }

  "lookup" should {
    "bring today's first matching row for any values" in forEveryTrial { (rng, rows, profile) =>
      val ref       = rightRows(rng, profile)
      val columns   = Vector("w", "x")
      val leftNames = rows.flatMap(_.keys).toSet
      val mapping   = JoinColumnNaming.resolveWithKey(leftNames, columns.distinct, None)
      val outputs   = columns.distinct.filter(mapping.contains)
      val nulls: Row = outputs.map(c => mapping(c) -> (null: Any)).toMap
      val bring      = (l: Row, m: Row) => l ++ outputs.map(c => mapping(c) -> m.getOrElse(c, null)).toMap
      val step       = LookupStep(PipelineStepId("l"), pid, 0, LookupConfig(SecondaryInput.Lane("r"), "k", "k", columns), now, now)
      val result     = Await.result(step.evaluate(rows, ctx(ref)), 1.minute)
      sameOutput(OldValueKeyedSteps.lookup(rows, ref, "k", "k", bring, l => l ++ nulls), result)
    }
  }

  "any step over many groups" should {
    "give today's order when thousands of different values spread over the hash trie" in {
      for (trial <- 0 until 12) {
        val rng  = new Random(900000L + trial)
        val n    = Vector(500, 1000, 3000, 6000)(trial % 4)
        val pool = Vector.tabulate(n / 2 + 1)(i => if (trial < 6) f"str_${rng.nextInt(1 << 20)}%07d" else rng.nextInt() * (i + 1): Any)
        val rows = Vector.tabulate(n)(i => Map[String, Any]("k" -> pool(rng.nextInt(pool.size)), "x" -> i, "i" -> i))
        val cfg  = AggregateConfig(Vector(AggregateField("k", "string")), Vector(Aggregation("s", "sum", "x")))
        sameOutput(OldValueKeyedSteps.aggregate(rows, cfg), AggregateStep(rows, cfg))
        val one = DedupeConfig(Vector("k"), "last")
        sameOutput(OldValueKeyedSteps.dedupe(rows, one), DedupeStep(rows, one))
      }
    }
  }

  "the generated inputs" should {
    "reach crowded hash codes, NaN boxes and mixed equal numbers (guard: the differential is not vacuous)" in {
      val rng    = new Random(1)
      val crowd  = new Draws(rng, 3)
      val values = Vector.fill(200)(crowd.value)
      values.groupBy(_.##).values.map(_.distinct.size).max should be > 8
      values.map(_.getClass.getSimpleName).toSet.size should be > 4
      val nans = Vector.fill(100)(new Draws(rng, 5).value).collect { case d: JDouble if d.isNaN => d }
      nans.size should be > 5
      show(nans.head) shouldBe "Double:NaN"
    }
  }
}
