package com.helio.domain.engine

import com.helio.domain.model.UserId
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.steps._
import com.helio.domain.model.{DataSource, DataSourceId, DatasetSource}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}

/** Per-op engine behaviour: window, unpivot and join (split out of InProcessPipelineEngineSpec). */
class InProcessPipelineEngineWindowJoinSpec extends AnyWordSpec with Matchers with HelioRouteTest  with InProcessPipelineEngineSpecSupport {

  "InProcessPipelineEngine" should {

    // HEL-376: window — partitions + orders rows, appending one derived
    // column per row while preserving row count and original row order.
    // See spec.md for the exact scenarios these mirror.

    "window: row_number assigns 1-based sequential positions per partition, preserving original row order" in {
      val rows = Seq(
        Map[String, Any]("category" -> "a", "amount" -> 10.0),
        Map[String, Any]("category" -> "b", "amount" -> 5.0),
        Map[String, Any]("category" -> "a", "amount" -> 30.0),
        Map[String, Any]("category" -> "a", "amount" -> 20.0),
        Map[String, Any]("category" -> "b", "amount" -> 15.0)
      )
      val cfg  = """{"partitionBy":["category"],"orderBy":[{"field":"amount","direction":"desc"}],"function":"row_number","outputColumn":"rn"}"""
      val step = makeStep("window", cfg)
      val result = run(rows, step)

      // Output row order matches the original input row order (design.md decision 3).
      result.map(_("category")) shouldBe Seq("a", "b", "a", "a", "b")

      // Partition "a": amounts 10, 30, 20 → desc order 30 (rn 1), 20 (rn 2), 10 (rn 3).
      result(0)("rn") shouldBe 3 // amount 10
      result(2)("rn") shouldBe 1 // amount 30
      result(3)("rn") shouldBe 2 // amount 20

      // Partition "b": amounts 5, 15 → desc order 15 (rn 1), 5 (rn 2).
      result(1)("rn") shouldBe 2 // amount 5
      result(4)("rn") shouldBe 1 // amount 15
    }

    "window: rank and dense_rank handle ties per standard SQL semantics" in {
      val rows = Seq(
        Map[String, Any]("category" -> "a", "amount" -> 30.0),
        Map[String, Any]("category" -> "a", "amount" -> 30.0),
        Map[String, Any]("category" -> "a", "amount" -> 20.0),
        Map[String, Any]("category" -> "a", "amount" -> 10.0)
      )

      val rankCfg = """{"partitionBy":["category"],"orderBy":[{"field":"amount","direction":"desc"}],"function":"rank","outputColumn":"r"}"""
      val rankResult = run(rows, makeStep("window", rankCfg))
      // Two tied rows share rank 1; the next distinct value's rank skips to 3.
      rankResult.map(_("r")) shouldBe Seq(1, 1, 3, 4)

      val denseCfg = """{"partitionBy":["category"],"orderBy":[{"field":"amount","direction":"desc"}],"function":"dense_rank","outputColumn":"dr"}"""
      val denseResult = run(rows, makeStep("window", denseCfg))
      // Two tied rows share rank 1; the next distinct value's rank increments by exactly 1.
      denseResult.map(_("dr")) shouldBe Seq(1, 1, 2, 3)
    }

    "window: running_sum accumulates numeric values in partition order" in {
      val rows = Seq(
        Map[String, Any]("category" -> "a", "day" -> 1, "amount" -> 10.0),
        Map[String, Any]("category" -> "a", "day" -> 2, "amount" -> 5.0),
        Map[String, Any]("category" -> "a", "day" -> 3, "amount" -> 20.0),
        Map[String, Any]("category" -> "b", "day" -> 1, "amount" -> 100.0)
      )
      val cfg  = """{"partitionBy":["category"],"orderBy":[{"field":"day","direction":"asc"}],"function":"running_sum","field":"amount","outputColumn":"cum"}"""
      val result = run(rows, makeStep("window", cfg))

      result(0)("cum") shouldBe 10.0
      result(1)("cum") shouldBe 15.0
      result(2)("cum") shouldBe 35.0
      result(3)("cum") shouldBe 100.0
    }

    "window: running_sum's non-numeric or absent field values contribute 0 (parity with aggregate's sum)" in {
      val rows = Seq(
        Map[String, Any]("category" -> "a", "day" -> 1, "amount" -> "not-a-number"),
        Map[String, Any]("category" -> "a", "day" -> 2, "amount" -> 5.0)
      )
      val cfg  = """{"partitionBy":["category"],"orderBy":[{"field":"day","direction":"asc"}],"function":"running_sum","field":"amount","outputColumn":"cum"}"""
      val result = run(rows, makeStep("window", cfg))

      result(0)("cum") shouldBe 0.0
      result(1)("cum") shouldBe 5.0
    }

    "window: running_sum without a field fails with a descriptive error" in {
      val rows = Seq(Map[String, Any]("category" -> "a", "amount" -> 10.0))
      val cfg  = """{"partitionBy":["category"],"orderBy":[],"function":"running_sum","outputColumn":"cum"}"""
      val ex = intercept[StepExecutionException](run(rows, makeStep("window", cfg)))
      ex.getMessage should include ("running_sum")
      ex.getMessage should include ("field")
    }

    "window: lag and lead read a neighboring row's field value within the partition" in {
      val rows = Seq(
        Map[String, Any]("category" -> "a", "day" -> 1, "amount" -> 10.0),
        Map[String, Any]("category" -> "a", "day" -> 2, "amount" -> 20.0),
        Map[String, Any]("category" -> "a", "day" -> 3, "amount" -> 30.0)
      )
      val lagCfg = """{"partitionBy":["category"],"orderBy":[{"field":"day","direction":"asc"}],"function":"lag","field":"amount","offset":1,"outputColumn":"prev"}"""
      run(rows, makeStep("window", lagCfg)).map(_("prev")) shouldBe Seq(null, 10.0, 20.0)

      val leadCfg = """{"partitionBy":["category"],"orderBy":[{"field":"day","direction":"asc"}],"function":"lead","field":"amount","offset":1,"outputColumn":"next"}"""
      run(rows, makeStep("window", leadCfg)).map(_("next")) shouldBe Seq(20.0, 30.0, null)
    }

    "window: lag and lead at partition edges emit null" in {
      val rows = Seq(
        Map[String, Any]("category" -> "a", "day" -> 1, "amount" -> 10.0),
        Map[String, Any]("category" -> "a", "day" -> 2, "amount" -> 20.0)
      )
      // offset 5 exceeds the partition size in both directions.
      val lagCfg = """{"partitionBy":["category"],"orderBy":[{"field":"day","direction":"asc"}],"function":"lag","field":"amount","offset":5,"outputColumn":"prev"}"""
      run(rows, makeStep("window", lagCfg)).map(_("prev")) shouldBe Seq(null, null)

      val leadCfg = """{"partitionBy":["category"],"orderBy":[{"field":"day","direction":"asc"}],"function":"lead","field":"amount","offset":5,"outputColumn":"next"}"""
      run(rows, makeStep("window", leadCfg)).map(_("next")) shouldBe Seq(null, null)
    }

    "window: lag/lead offset defaults to 1 when absent" in {
      val rows = Seq(
        Map[String, Any]("category" -> "a", "day" -> 1, "amount" -> 10.0),
        Map[String, Any]("category" -> "a", "day" -> 2, "amount" -> 20.0)
      )
      val cfg  = """{"partitionBy":["category"],"orderBy":[{"field":"day","direction":"asc"}],"function":"lag","field":"amount","outputColumn":"prev"}"""
      run(rows, makeStep("window", cfg)).map(_("prev")) shouldBe Seq(null, 10.0)
    }

    "window: non-positive offset fails with a descriptive error" in {
      val rows = Seq(Map[String, Any]("category" -> "a", "amount" -> 10.0))
      val cfg  = """{"partitionBy":["category"],"orderBy":[],"function":"lag","field":"amount","offset":0,"outputColumn":"prev"}"""
      val ex = intercept[StepExecutionException](run(rows, makeStep("window", cfg)))
      ex.getMessage should include ("offset")
    }

    "window: unsupported function fails at execute time with a descriptive error" in {
      val rows = Seq(Map[String, Any]("category" -> "a", "amount" -> 10.0))
      val cfg  = """{"partitionBy":["category"],"orderBy":[],"function":"median","outputColumn":"m"}"""
      val ex = intercept[StepExecutionException](run(rows, makeStep("window", cfg)))
      ex.getMessage should include ("median")
      ex.getMessage should include ("row_number")
      ex.getMessage should include ("rank")
      ex.getMessage should include ("dense_rank")
      ex.getMessage should include ("running_sum")
      ex.getMessage should include ("lag")
      ex.getMessage should include ("lead")
    }

    "window: outputColumn overwrites an existing field of the same name" in {
      val rows = Seq(Map[String, Any]("category" -> "a", "amount" -> 10.0, "rn" -> "placeholder"))
      val cfg  = """{"partitionBy":["category"],"orderBy":[{"field":"amount","direction":"asc"}],"function":"row_number","outputColumn":"rn"}"""
      run(rows, makeStep("window", cfg)).head("rn") shouldBe 1
    }

    "window: empty partitionBy collapses all rows into a single partition" in {
      val rows = Seq(
        Map[String, Any]("amount" -> 10.0),
        Map[String, Any]("amount" -> 30.0),
        Map[String, Any]("amount" -> 20.0)
      )
      val cfg  = """{"partitionBy":[],"orderBy":[{"field":"amount","direction":"desc"}],"function":"row_number","outputColumn":"rn"}"""
      run(rows, makeStep("window", cfg)).map(_("rn")) shouldBe Seq(3, 1, 2)
    }

    "window: a null partitionBy field value is a valid partition key" in {
      val rows = Seq(
        Map[String, Any]("category" -> null, "amount" -> 10.0),
        Map[String, Any]("category" -> null, "amount" -> 20.0)
      )
      val cfg  = """{"partitionBy":["category"],"orderBy":[{"field":"amount","direction":"asc"}],"function":"row_number","outputColumn":"rn"}"""
      run(rows, makeStep("window", cfg)).map(_("rn")) shouldBe Seq(1, 2)
    }

    // HEL-380: unpivot — reshapes wide rows into long rows, one output row
    // per (input row, valueVar). See spec.md for the exact scenarios these
    // mirror.

    "unpivot: basic unpivot with two value columns" in {
      val rows = Seq(Map[String, Any]("region" -> "west", "jan" -> 10, "feb" -> 20))
      val cfg  = """{"idVars":["region"],"valueVars":["jan","feb"],"varName":"month","valueName":"amount"}"""
      val step = makeStep("unpivot", cfg)
      val result = run(rows, step)

      result should have size 2
      result(0) shouldBe Map("region" -> "west", "month" -> "jan", "amount" -> 10)
      result(1) shouldBe Map("region" -> "west", "month" -> "feb", "amount" -> 20)
    }

    "unpivot: row count multiplies by the number of valueVars" in {
      val rows = Seq(
        Map[String, Any]("id" -> 1, "a" -> 1, "b" -> 2, "c" -> 3),
        Map[String, Any]("id" -> 2, "a" -> 4, "b" -> 5, "c" -> 6)
      )
      val cfg  = """{"idVars":["id"],"valueVars":["a","b","c"],"varName":"variable","valueName":"value"}"""
      val step = makeStep("unpivot", cfg)
      val result = run(rows, step)

      result should have size 6
    }

    "unpivot: default varName/valueName apply when omitted from config" in {
      val rows = Seq(Map[String, Any]("id" -> 1, "a" -> 5))
      val cfg  = """{"idVars":["id"],"valueVars":["a"]}"""
      val step = makeStep("unpivot", cfg)
      val result = run(rows, step)

      result should have size 1
      result.head shouldBe Map("id" -> 1, "variable" -> "a", "value" -> 5)
    }

    "unpivot: missing idVars or valueVars field yields null, not a dropped row" in {
      val rows = Seq(Map[String, Any]("id" -> 1))
      val cfg  = """{"idVars":["id","missingId"],"valueVars":["missingValue"],"varName":"variable","valueName":"value"}"""
      val step = makeStep("unpivot", cfg)
      val result = run(rows, step)

      result should have size 1
      result.head shouldBe Map("id" -> 1, "missingId" -> null, "variable" -> "missingValue", "value" -> null)
    }

    "unpivot: valueName collides with an idVars field name — valueName wins" in {
      val rows = Seq(Map[String, Any]("value" -> "keep-me", "a" -> 5))
      val cfg  = """{"idVars":["value"],"valueVars":["a"],"varName":"variable","valueName":"value"}"""
      val step = makeStep("unpivot", cfg)
      val result = run(rows, step)

      result.head("value") shouldBe 5
    }

    "unpivot: empty valueVars produces zero output rows per input row" in {
      // Design.md's row-multiplication formula (N input rows * len(valueVars))
      // degrades to zero when valueVars is empty — no special-casing in the
      // engine, just an inner loop with nothing to iterate.
      val rows = Seq(
        Map[String, Any]("id" -> 1, "a" -> 5),
        Map[String, Any]("id" -> 2, "a" -> 6)
      )
      val cfg  = """{"idVars":["id"],"valueVars":[],"varName":"variable","valueName":"value"}"""
      val step = makeStep("unpivot", cfg)
      val result = run(rows, step)

      result shouldBe empty
    }

    "join op: performs inner join on joinKey" in {
      val leftRows = Seq(
        Map[String, Any]("id" -> "1", "left_val" -> "a"),
        Map[String, Any]("id" -> "2", "left_val" -> "b"),
        Map[String, Any]("id" -> "3", "left_val" -> "c")  // no match → excluded in inner join
      )
      val rightConfig = buildStaticConfig(
        Seq("id", "dept"),
        Seq(
          Map[String, Any]("id" -> "1", "dept" -> "eng"),
          Map[String, Any]("id" -> "2", "dept" -> "mkt")
        )
      )
      val rightDs = DatasetSource(
        id        = DataSourceId("ds-right"),
        name      = "right",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
      )
      val rightConfigJson = rightConfig
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(if (dsId.value == "ds-right") Some(rightDs) else None)
        override def readDatasetRows(dsId: DataSourceId): Future[Option[JsObject]] =
          Future.successful(if (dsId.value == "ds-right") Some(rightConfigJson) else None)
      }
      val step = makeStep("join",
        """{ "secondaryInput": { "kind": "source", "dataSourceId": "ds-right" }, "joinKey": "id", "joinType": "inner" }""")
      val result = Await.result(engine.execute(leftRows, Seq(step), mockRepo), 5.seconds)

      result should have size 2
      result.map(_("left_val")) should contain allOf ("a", "b")
      result.map(_("dept"))     should contain allOf ("eng", "mkt")
    }

    "join op: left join retains unmatched left rows" in {
      val leftRows = Seq(
        Map[String, Any]("id" -> "1", "left_val" -> "a"),
        Map[String, Any]("id" -> "99", "left_val" -> "orphan")
      )
      val rightConfig = buildStaticConfig(
        Seq("id", "dept"),
        Seq(Map[String, Any]("id" -> "1", "dept" -> "eng"))
      )
      val rightDs = DatasetSource(
        id        = DataSourceId("ds-right-left"),
        name      = "right",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
      )
      val rightConfigJson = rightConfig
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(if (dsId.value == "ds-right-left") Some(rightDs) else None)
        override def readDatasetRows(dsId: DataSourceId): Future[Option[JsObject]] =
          Future.successful(if (dsId.value == "ds-right-left") Some(rightConfigJson) else None)
      }
      val step = makeStep("join",
        """{ "secondaryInput": { "kind": "source", "dataSourceId": "ds-right-left" }, "joinKey": "id", "joinType": "left" }""")
      val result = Await.result(engine.execute(leftRows, Seq(step), mockRepo), 5.seconds)

      result should have size 2  // orphan row retained
      result.map(_("left_val")) should contain ("orphan")
    }
  }
}
