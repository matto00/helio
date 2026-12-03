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

/** Per-op engine behaviour: union, lookup and multi-step runs (split out of InProcessPipelineEngineSpec). */
class InProcessPipelineEngineUnionLookupSpec extends AnyWordSpec with Matchers with HelioRouteTest  with InProcessPipelineEngineSpecSupport {

  "InProcessPipelineEngine" should {

    // HEL-384 — union op: byPosition/byName execution, error paths.

    "union op: byPosition appends rows with no column reconciliation" in {
      val currentRows = Seq(Map[String, Any]("a" -> 1, "b" -> 2))
      val otherConfig = buildStaticConfig(
        Seq("a", "b"),
        Seq(Map[String, Any]("a" -> 3, "b" -> 4))
      )
      val otherDs = DatasetSource(
        id        = DataSourceId("ds-union-position"),
        name      = "other",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
      )
      val otherConfigJson = otherConfig
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(if (dsId.value == "ds-union-position") Some(otherDs) else None)
        override def readDatasetRows(dsId: DataSourceId): Future[Option[JsObject]] =
          Future.successful(if (dsId.value == "ds-union-position") Some(otherConfigJson) else None)
      }
      val step = makeStep("union",
        """{ "secondaryInput": { "kind": "source", "dataSourceId": "ds-union-position" }, "mode": "byPosition" }""")
      val result = Await.result(engine.execute(currentRows, Seq(step), mockRepo), 5.seconds)

      result shouldBe Seq(
        Map[String, Any]("a" -> 1, "b" -> 2),
        Map[String, Any]("a" -> 3, "b" -> 4)
      )
    }

    "union op: byName aligns on column names and backfills missing columns with null" in {
      val currentRows = Seq(Map[String, Any]("a" -> 1, "b" -> 2))
      val otherConfig = buildStaticConfig(
        Seq("a", "c"),
        Seq(Map[String, Any]("a" -> 3, "c" -> 5))
      )
      val otherDs = DatasetSource(
        id        = DataSourceId("ds-union-name"),
        name      = "other",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
      )
      val otherConfigJson = otherConfig
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(if (dsId.value == "ds-union-name") Some(otherDs) else None)
        override def readDatasetRows(dsId: DataSourceId): Future[Option[JsObject]] =
          Future.successful(if (dsId.value == "ds-union-name") Some(otherConfigJson) else None)
      }
      val step = makeStep("union",
        """{ "secondaryInput": { "kind": "source", "dataSourceId": "ds-union-name" }, "mode": "byName" }""")
      val result = Await.result(engine.execute(currentRows, Seq(step), mockRepo), 5.seconds)

      result shouldBe Seq(
        Map[String, Any]("a" -> 1, "b" -> 2, "c" -> null),
        Map[String, Any]("a" -> 3, "b" -> null, "c" -> 5)
      )
    }

    "union op: byName with identical column sets behaves like byPosition (no null backfill)" in {
      val currentRows = Seq(Map[String, Any]("a" -> 1, "b" -> 2))
      val otherConfig = buildStaticConfig(
        Seq("a", "b"),
        Seq(Map[String, Any]("a" -> 3, "b" -> 4))
      )
      val otherDs = DatasetSource(
        id        = DataSourceId("ds-union-name-same"),
        name      = "other",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
      )
      val otherConfigJson = otherConfig
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(if (dsId.value == "ds-union-name-same") Some(otherDs) else None)
        override def readDatasetRows(dsId: DataSourceId): Future[Option[JsObject]] =
          Future.successful(if (dsId.value == "ds-union-name-same") Some(otherConfigJson) else None)
      }
      val step = makeStep("union",
        """{ "secondaryInput": { "kind": "source", "dataSourceId": "ds-union-name-same" }, "mode": "byName" }""")
      val result = Await.result(engine.execute(currentRows, Seq(step), mockRepo), 5.seconds)

      result shouldBe Seq(
        Map[String, Any]("a" -> 1, "b" -> 2),
        Map[String, Any]("a" -> 3, "b" -> 4)
      )
    }

    "union op: missing secondaryInput dataSourceId fails at execute time" in {
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(None)
      }
      val step = makeStep("union", """{ "mode": "byPosition" }""")
      val ex = intercept[StepExecutionException] {
        Await.result(engine.execute(sampleRows, Seq(step), mockRepo), 5.seconds)
      }
      ex.getMessage should include ("DataSource not found for union")
    }

    "union op: unresolvable secondaryInput dataSourceId fails at execute time, naming the id" in {
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(None)
      }
      val step = makeStep("union",
        """{ "secondaryInput": { "kind": "source", "dataSourceId": "does-not-exist" }, "mode": "byPosition" }""")
      val ex = intercept[StepExecutionException] {
        Await.result(engine.execute(sampleRows, Seq(step), mockRepo), 5.seconds)
      }
      ex.getMessage should include ("does-not-exist")
    }

    "union op: unsupported mode fails at execute time, naming the value and supported modes" in {
      val otherDs = DatasetSource(
        id        = DataSourceId("ds-union-badmode"),
        name      = "other",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
      )
      val otherConfigJson = buildStaticConfig(Seq("a"), Seq(Map[String, Any]("a" -> 1)))
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(if (dsId.value == "ds-union-badmode") Some(otherDs) else None)
        override def readDatasetRows(dsId: DataSourceId): Future[Option[JsObject]] =
          Future.successful(if (dsId.value == "ds-union-badmode") Some(otherConfigJson) else None)
      }
      val step = makeStep("union",
        """{ "secondaryInput": { "kind": "source", "dataSourceId": "ds-union-badmode" }, "mode": "byColumn" }""")
      val ex = intercept[StepExecutionException] {
        Await.result(engine.execute(sampleRows, Seq(step), mockRepo), 5.seconds)
      }
      ex.getMessage should include ("byColumn")
      ex.getMessage should include ("byPosition")
      ex.getMessage should include ("byName")
    }

    // HEL-386 — lookup op: single-key left-join match/no-match/multi-match/
    // collision behavior, plus error paths.

    "lookup op: matching row is enriched with only the named columns" in {
      val currentRows = Seq(Map[String, Any]("code" -> "A", "qty" -> 5))
      val refConfig = buildStaticConfig(
        Seq("code", "label", "price"),
        Seq(Map[String, Any]("code" -> "A", "label" -> "Apple", "price" -> 1.5))
      )
      val refDs = DatasetSource(
        id        = DataSourceId("ds-lookup-match"),
        name      = "reference",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
      )
      val refConfigJson = refConfig
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(if (dsId.value == "ds-lookup-match") Some(refDs) else None)
        override def readDatasetRows(dsId: DataSourceId): Future[Option[JsObject]] =
          Future.successful(if (dsId.value == "ds-lookup-match") Some(refConfigJson) else None)
      }
      val step = makeStep("lookup",
        """{ "secondaryInput": { "kind": "source", "dataSourceId": "ds-lookup-match" }, "sourceKey": "code", "lookupKey": "code", "columns": ["label"] }""")
      val result = Await.result(engine.execute(currentRows, Seq(step), mockRepo), 5.seconds)

      result shouldBe Seq(Map[String, Any]("code" -> "A", "qty" -> 5, "label" -> "Apple"))
    }

    "lookup op: unmatched row is null-filled, not dropped (left join)" in {
      val currentRows = Seq(Map[String, Any]("code" -> "B", "qty" -> 2))
      val refConfig = buildStaticConfig(
        Seq("code", "label"),
        Seq(Map[String, Any]("code" -> "A", "label" -> "Apple"))
      )
      val refDs = DatasetSource(
        id        = DataSourceId("ds-lookup-nomatch"),
        name      = "reference",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
      )
      val refConfigJson = refConfig
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(if (dsId.value == "ds-lookup-nomatch") Some(refDs) else None)
        override def readDatasetRows(dsId: DataSourceId): Future[Option[JsObject]] =
          Future.successful(if (dsId.value == "ds-lookup-nomatch") Some(refConfigJson) else None)
      }
      val step = makeStep("lookup",
        """{ "secondaryInput": { "kind": "source", "dataSourceId": "ds-lookup-nomatch" }, "sourceKey": "code", "lookupKey": "code", "columns": ["label"] }""")
      val result = Await.result(engine.execute(currentRows, Seq(step), mockRepo), 5.seconds)

      result shouldBe Seq(Map[String, Any]("code" -> "B", "qty" -> 2, "label" -> null))
    }

    "lookup op: duplicate reference keys use the first match, row count unchanged" in {
      val currentRows = Seq(Map[String, Any]("code" -> "A"))
      val refConfig = buildStaticConfig(
        Seq("code", "label"),
        Seq(
          Map[String, Any]("code" -> "A", "label" -> "First"),
          Map[String, Any]("code" -> "A", "label" -> "Second")
        )
      )
      val refDs = DatasetSource(
        id        = DataSourceId("ds-lookup-multi"),
        name      = "reference",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
      )
      val refConfigJson = refConfig
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(if (dsId.value == "ds-lookup-multi") Some(refDs) else None)
        override def readDatasetRows(dsId: DataSourceId): Future[Option[JsObject]] =
          Future.successful(if (dsId.value == "ds-lookup-multi") Some(refConfigJson) else None)
      }
      val step = makeStep("lookup",
        """{ "secondaryInput": { "kind": "source", "dataSourceId": "ds-lookup-multi" }, "sourceKey": "code", "lookupKey": "code", "columns": ["label"] }""")
      val result = Await.result(engine.execute(currentRows, Seq(step), mockRepo), 5.seconds)

      result should have size 1
      result shouldBe Seq(Map[String, Any]("code" -> "A", "label" -> "First"))
    }

    "lookup op: column collision — left value kept, reference value exposed as right_<name> (HEL-1250)" in {
      val currentRows = Seq(Map[String, Any]("code" -> "A", "qty" -> 5))
      val refConfig = buildStaticConfig(
        Seq("code", "qty"),
        Seq(Map[String, Any]("code" -> "A", "qty" -> 99))
      )
      val refDs = DatasetSource(
        id        = DataSourceId("ds-lookup-collision"),
        name      = "reference",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
      )
      val refConfigJson = refConfig
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(if (dsId.value == "ds-lookup-collision") Some(refDs) else None)
        override def readDatasetRows(dsId: DataSourceId): Future[Option[JsObject]] =
          Future.successful(if (dsId.value == "ds-lookup-collision") Some(refConfigJson) else None)
      }
      val step = makeStep("lookup",
        """{ "secondaryInput": { "kind": "source", "dataSourceId": "ds-lookup-collision" }, "sourceKey": "code", "lookupKey": "code", "columns": ["qty"] }""")
      val result = Await.result(engine.execute(currentRows, Seq(step), mockRepo), 5.seconds)

      result shouldBe Seq(Map[String, Any]("code" -> "A", "qty" -> 5, "right_qty" -> 99))
    }

    "lookup op: only named columns are brought in, other reference fields dropped" in {
      val currentRows = Seq(Map[String, Any]("code" -> "A", "qty" -> 5))
      val refConfig = buildStaticConfig(
        Seq("code", "label", "price"),
        Seq(Map[String, Any]("code" -> "A", "label" -> "Apple", "price" -> 1.5))
      )
      val refDs = DatasetSource(
        id        = DataSourceId("ds-lookup-onlynamed"),
        name      = "reference",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
      )
      val refConfigJson = refConfig
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(if (dsId.value == "ds-lookup-onlynamed") Some(refDs) else None)
        override def readDatasetRows(dsId: DataSourceId): Future[Option[JsObject]] =
          Future.successful(if (dsId.value == "ds-lookup-onlynamed") Some(refConfigJson) else None)
      }
      val step = makeStep("lookup",
        """{ "secondaryInput": { "kind": "source", "dataSourceId": "ds-lookup-onlynamed" }, "sourceKey": "code", "lookupKey": "code", "columns": ["label"] }""")
      val result = Await.result(engine.execute(currentRows, Seq(step), mockRepo), 5.seconds)

      result.head.keys should not contain "price"
    }

    "lookup op: missing secondaryInput dataSourceId fails at execute time" in {
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(None)
      }
      val step = makeStep("lookup", """{ "sourceKey": "code", "lookupKey": "code", "columns": ["label"] }""")
      val ex = intercept[StepExecutionException] {
        Await.result(engine.execute(sampleRows, Seq(step), mockRepo), 5.seconds)
      }
      ex.getMessage should include ("DataSource not found for lookup")
    }

    "lookup op: unresolvable secondaryInput dataSourceId fails at execute time, naming the id" in {
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(None)
      }
      val step = makeStep("lookup",
        """{ "secondaryInput": { "kind": "source", "dataSourceId": "does-not-exist" }, "sourceKey": "code", "lookupKey": "code", "columns": ["label"] }""")
      val ex = intercept[StepExecutionException] {
        Await.result(engine.execute(sampleRows, Seq(step), mockRepo), 5.seconds)
      }
      ex.getMessage should include ("does-not-exist")
    }

    "multi-step: applies steps in order" in {
      val renameStep  = makeStep("rename",  """{ "renames": { "name": "person" } }""")
      val computeStep = makeStep("compute", """{ "column": "age_doubled", "expression": "age + age" }""")
      val castStep    = makeStep("cast",    """{ "casts": { "age": "integer" } }""")

      val result = run(sampleRows, renameStep, computeStep, castStep)

      result.head.keys should contain ("person")
      result.head.keys should not contain "name"
      result.head("age_doubled") shouldBe 60.0
      result.head("age") shouldBe 30
    }
  }
}
