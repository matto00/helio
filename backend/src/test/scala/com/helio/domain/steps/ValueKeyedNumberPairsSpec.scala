package com.helio.domain.steps

import com.helio.domain.model.{PipelineExecutionContext, PipelineId, PipelineStepId}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.SameHashNames
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2222 design D3a: the two classes of number pairs that Scala's `==` joins although they are not the same number, and what the steps do with them now.
 *  Pinned so that a change to either rule is a decision, not a drift. The differential test ([[ValueKeyedDifferentialSpec]]) never builds them.
 *   - an `R` pair: equal only through rounding (a `Float` at or past 2^24, a `Double` at or past 2^53), with one `##`;
 *   - an `H` pair: `==` with two different `##`. */
class ValueKeyedNumberPairsSpec extends AnyWordSpec with Matchers {
  private type Row = Map[String, Any]
  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val now                           = Instant.now()

  /** `Float` 2^57 and the `Long` 2^57 + 2^32 + 1: equal as `Float`s, different numbers, one `##` (design round 4, F2). */
  private val rFloat: Any = (1L << 57).toFloat
  private val rLong: Any  = (1L << 57) + (1L << 32) + 1L

  /** A `Long` and a `Double` that `==` but have two `##`. */
  private val hLong: Any   = 9007199254740993L
  private val hDouble: Any = 9007199254740992.0

  private def crowdAt(h: Int): Vector[Any] = Vector.tabulate(10)(i => SameHashNames.withHash(h, SameHashNames.colliding(i, 4)))

  private def keyRows(keys: Seq[Any]): Vector[Row] = keys.zipWithIndex.map { case (k, i) => Map[String, Any]("k" -> k, "w" -> i) }.toVector

  private def leftRows(keys: Seq[Any]): Vector[Row] = keys.map(k => Map[String, Any]("k" -> k)).toVector

  private def ctx(lane: Seq[Row]): PipelineExecutionContext =
    PipelineExecutionContext(
      dataSourceRepo = new DataSourceRepository(null)(ec),
      loadSource     = _ => Future.failed(new IllegalStateException("unused")),
      resolveLane    = id => if (id == "r") Some(lane) else None
    )

  private def joinOf(joinType: String, left: Seq[Row], right: Seq[Row]): Seq[Row] =
    Await.result(
      JoinStep(PipelineStepId("j"), PipelineId("p"), 0, JoinConfig(SecondaryInput.Lane("r"), "k", joinType), now, now).evaluate(left, ctx(right)),
      1.minute
    )

  private def lookupOf(left: Seq[Row], right: Seq[Row]): Seq[Row] =
    Await.result(
      LookupStep(PipelineStepId("l"), PipelineId("p"), 0, LookupConfig(SecondaryInput.Lane("r"), "k", "k", Vector("w")), now, now).evaluate(left, ctx(right)),
      1.minute
    )

  private def groupCount(keys: Seq[Any]): Int =
    AggregateStep(keyRows(keys), AggregateConfig(Vector(AggregateField("k", "string")), Vector(Aggregation("c", "count", "w")))).size

  "the premises of the pairs" should {
    "hold: the R pair is == with one ## and different values, the H pair is == with two ##" in {
      (rFloat == rLong) shouldBe true
      rFloat.## shouldBe rLong.##
      rFloat.asInstanceOf[Float].toDouble.toLong should not be rLong.asInstanceOf[Long]
      (hLong == hDouble) shouldBe true
      hLong.## should not be hDouble.##
      (BigDecimal("4E19") == 4.0e19) shouldBe true
      BigDecimal("4E19").## should not be (4.0e19).##
    }
  }

  "an R pair" should {
    "be one group while its ## holds 8 keys or fewer, as before" in {
      groupCount(Vector(rFloat, rLong)) shouldBe 1
      groupCount(crowdAt(rFloat.##).take(6) ++ Vector(rFloat, rLong)) shouldBe 7
    }

    "split exactly when 9 keys already hold the ## as the second member arrives (the threshold, off-by-one guard)" in {
      groupCount(crowdAt(rFloat.##).take(7) ++ Vector(rFloat, rLong)) shouldBe 8
      groupCount(crowdAt(rFloat.##).take(8) ++ Vector(rFloat, rLong)) shouldBe 10
    }

    "be two groups when its ## holds 9 keys or more (chosen values only)" in {
      groupCount(crowdAt(rFloat.##) ++ Vector(rFloat, rLong)) shouldBe 12
      OldValueKeyedSteps.aggregate(
        keyRows(crowdAt(rFloat.##) ++ Vector(rFloat, rLong)),
        AggregateConfig(Vector(AggregateField("k", "string")), Vector(Aggregation("c", "count", "w")))
      ).size shouldBe 11
    }

    "match in a lookup while its ## holds 8 keys or fewer, and not when it holds 9 or more" in {
      val left = leftRows(Vector(rFloat))
      lookupOf(left, keyRows(Vector(rLong))).head.get("w") shouldBe Some(0)
      lookupOf(left, keyRows(crowdAt(rFloat.##) :+ rLong)).head.get("w") shouldBe Some(null)
    }
  }

  "count_distinct" should {
    "count a Long, a Double and a BigDecimal of 2^60 as one value, as groupBy and distinct do (today's toSet could count them as three; chosen values only)" in {
      val values: Vector[Any] = Vector(1L << 60, math.pow(2, 60), BigDecimal(BigInt(1) << 60), BigDecimal(BigInt(1) << 60), 1L << 60)
      val cfg                 = AggregateConfig(Vector.empty, Vector(Aggregation("d", "count_distinct", "k")))
      AggregateStep(keyRows(values), cfg).head.get("d") shouldBe Some(1L)
    }
  }

  "an H pair" should {
    "be two groups, as before" in {
      groupCount(Vector(hLong, hDouble)) shouldBe 2
    }

    "never match in a join (inner and left) or in a lookup" in {
      val left  = leftRows(Vector(hLong))
      val right = keyRows(Vector(hDouble))
      joinOf("inner", left, right) shouldBe empty
      joinOf("left", left, right) shouldBe left
      lookupOf(left, right).head.get("w") shouldBe Some(null)
    }

    "count as two values in count_distinct, where today's toSet (== with no hash check) counts one (chosen values only)" in {
      val cfg = AggregateConfig(Vector.empty, Vector(Aggregation("d", "count_distinct", "k")))
      AggregateStep(keyRows(Vector(hLong, hDouble)), cfg).head.get("d") shouldBe Some(2L)
      AggregateStep(keyRows(Vector(BigDecimal("4E19"), 4.0e19)), cfg).head.get("d") shouldBe Some(2L)
      OldValueKeyedSteps.aggregate(keyRows(Vector(hLong, hDouble)), cfg).head.get("d") shouldBe Some(1L)
    }

    "never match when it is an exactly equal BigDecimal and Double" in {
      val left  = leftRows(Vector(BigDecimal("4E19")))
      val right = keyRows(Vector(4.0e19))
      joinOf("inner", left, right) shouldBe empty
      lookupOf(left, right).head.get("w") shouldBe Some(null)
    }
  }
}
