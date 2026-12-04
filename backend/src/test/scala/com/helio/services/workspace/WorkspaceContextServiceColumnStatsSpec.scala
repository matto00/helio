package com.helio.services.workspace

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.domain.engine.SchemaField
import com.helio.api.JsonProtocols
import com.helio.domain._
import com.helio.domain.model._
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json.{JsNull, JsNumber, JsObject, JsString}

/** HEL-1975: the column-statistics tests of [[WorkspaceContextServiceSpec]]; same subjects, shared setup in [[WorkspaceContextServiceSupport]]. */
class WorkspaceContextServiceColumnStatsSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport with WorkspaceContextServiceSupport {

  // ── HEL-373 5.1 Column statistics via assemble (DB-backed integration) ──

  "assemble (HEL-373 5.1 columnStats)" should {
    "report min/max/mean for a numeric column, distinctCount/exampleValues for a string column" in {
      val source   = createSource(userA, "colstats-source")
      val pipeline = createPipeline(userA, source.id, "colstats-pipeline", "colstats-output")

      setDataTypeFields(pipeline.outputId, Vector(
        DataField("status", "Status", "string", nullable = true),
        DataField("amount", "Amount", "float", nullable = false)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, Seq(
        JsObject("status" -> JsString("active"), "amount" -> JsNumber(10)),
        JsObject("status" -> JsString("inactive"), "amount" -> JsNumber(20)),
        JsObject("status" -> JsNull, "amount" -> JsNumber(30))
      ), explicitRootId = None))

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))

      val status = entry.columnStats("status")
      status.distinctCount shouldBe 2
      status.distinctCountCapped shouldBe false
      status.exampleValues should contain theSameElementsAs Vector(JsString("active"), JsString("inactive"))
      status.min shouldBe None
      status.max shouldBe None
      status.mean shouldBe None

      val amount = entry.columnStats("amount")
      amount.min shouldBe Some(10.0)
      amount.max shouldBe Some(30.0)
      amount.mean shouldBe Some(20.0)
    }

    "report no min/max/mean for a numeric-declared column whose values are unparseable strings" in {
      val source   = createSource(userA, "colstats-garbage-source")
      val pipeline = createPipeline(userA, source.id, "colstats-garbage-pipeline", "colstats-garbage-output")

      setDataTypeFields(pipeline.outputId, Vector(DataField("amount", "Amount", "float", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, Seq(
        JsObject("amount" -> JsString("n/a")),
        JsObject("amount" -> JsString("n/a"))
      ), explicitRootId = None))

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))

      val amount = entry.columnStats("amount")
      amount.min shouldBe None
      amount.max shouldBe None
      amount.mean shouldBe None
    }

    "report min/max/mean for a numeric-declared column whose values are string-encoded numbers (CSV case)" in {
      val source   = createSource(userA, "colstats-csv-source")
      val pipeline = createPipeline(userA, source.id, "colstats-csv-pipeline", "colstats-csv-output")

      setDataTypeFields(pipeline.outputId, Vector(DataField("amount", "Amount", "integer", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, Seq(
        JsObject("amount" -> JsString("10")),
        JsObject("amount" -> JsString("20"))
      ), explicitRootId = None))

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))

      val amount = entry.columnStats("amount")
      amount.min shouldBe Some(10.0)
      amount.max shouldBe Some(20.0)
      amount.mean shouldBe Some(15.0)
    }

    // HEL-1424: workspace-context columns report the stored nullability; a legacy field with none reads true.
    "report stored nullable per column, and true for a legacy field with none (HEL-1424)" in {
      val source   = createSource(userA, "nullable-source")
      val pipeline = createPipeline(userA, source.id, "nullable-pipeline", "nullable-output")

      await(outputRepo.updateSchemaInternal(OutputId(pipeline.outputId), Vector(
        SchemaField("a", "string", Some(false)),
        SchemaField("b", "string", Some(true)),
        SchemaField("legacy", "string")
      )))

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))
      entry.columns.map(c => c.name -> c.nullable).toMap shouldBe Map("a" -> false, "b" -> true, "legacy" -> true)
    }

    "report nullRate 1, distinctCount 0, and no min/max for an all-null column" in {
      val source   = createSource(userA, "colstats-allnull-source")
      val pipeline = createPipeline(userA, source.id, "colstats-allnull-pipeline", "colstats-allnull-output")

      setDataTypeFields(pipeline.outputId, Vector(DataField("notes", "Notes", "string", nullable = true)))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, Seq(
        JsObject("notes" -> JsNull),
        JsObject("notes" -> JsNull)
      ), explicitRootId = None))

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))

      val notes = entry.columnStats("notes")
      notes.nullRate shouldBe 1.0
      notes.distinctCount shouldBe 0
      notes.min shouldBe None
    }

    "report columnStats entries with nullRate 0/distinctCount 0 for a DataType with no run snapshot, " +
      "not omitted (5.1 branch precision)" in {
      val source   = createSource(userA, "colstats-norun-source")
      val pipeline = createPipeline(userA, source.id, "colstats-norun-pipeline", "colstats-norun-output")

      setDataTypeFields(pipeline.outputId, Vector(DataField("id", "Id", "string", nullable = false)))

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))

      entry.columnStats.keySet shouldBe Set("id")
      entry.columnStats("id").nullRate shouldBe 0.0
      entry.columnStats("id").distinctCount shouldBe 0
    }

    "report no columnStats entry for a wide DataType's overflow columns, both empty-snapshot and non-empty" in {
      val source   = createSource(userA, "colstats-wide-source")
      val pipeline = createPipeline(userA, source.id, "colstats-wide-pipeline", "colstats-wide-output")

      val wideFields = (0 until 45).map(i => DataField(s"col$i", s"col$i", "string", nullable = false)).toVector
      setDataTypeFields(pipeline.outputId, wideFields)

      val emptyResp  = await(service.assemble(userA))
      val emptyEntry = emptyResp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))
      emptyEntry.columnStats.keySet should have size 40
      emptyEntry.columnStats.keySet should contain("col39")
      emptyEntry.columnStats.keySet should not contain "col40"

      val wideRow = JsObject(wideFields.map(f => f.name -> JsString(f.name)).toMap)
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, Seq(wideRow), explicitRootId = None))
      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))
      entry.columnStats.keySet should have size 40
      entry.columnStats.keySet should contain("col39")
      entry.columnStats.keySet should not contain "col40"
    }

    "report distinctCountCapped true for a high-cardinality column" in {
      val source   = createSource(userA, "colstats-highcard-source")
      val pipeline = createPipeline(userA, source.id, "colstats-highcard-pipeline", "colstats-highcard-output")

      setDataTypeFields(pipeline.outputId, Vector(DataField("id", "Id", "string", nullable = false)))
      val rows = (0 until 150).map(i => JsObject("id" -> JsString(s"id-$i")))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, rows, explicitRootId = None))

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))

      entry.columnStats("id").distinctCountCapped shouldBe true
      entry.columnStats("id").distinctCount shouldBe 100
    }

    "have no columnStats entry for a Content-category column" in {
      val source   = createSource(userA, "colstats-content-source")
      val pipeline = createPipeline(userA, source.id, "colstats-content-pipeline", "colstats-content-output")

      setDataTypeFields(pipeline.outputId, Vector(
        DataField("title", "Title", "string", nullable = false),
        DataField("body", "Body", "string-body", nullable = true)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, Seq(
        JsObject("title" -> JsString("doc"), "body" -> JsString("y" * 500))
      ), explicitRootId = None))

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))

      entry.columnStats.keySet should not contain "body"
      entry.columnStats.keySet should contain("title")
    }

    "produce identical columnStats across two calls over an unchanged snapshot (determinism)" in {
      val source   = createSource(userA, "colstats-determinism-source")
      val pipeline = createPipeline(userA, source.id, "colstats-determinism-pipeline", "colstats-determinism-output")

      setDataTypeFields(pipeline.outputId, Vector(
        DataField("status", "Status", "string", nullable = false),
        DataField("amount", "Amount", "float", nullable = false)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, Seq(
        JsObject("status" -> JsString("b"), "amount" -> JsNumber(3)),
        JsObject("status" -> JsString("a"), "amount" -> JsNumber(1)),
        JsObject("status" -> JsString("a"), "amount" -> JsNumber(2))
      ), explicitRootId = None))

      val first  = await(service.assemble(userA)).dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("missing"))
      val second = await(service.assemble(userA)).dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("missing"))

      first.columnStats shouldBe second.columnStats
    }
  }

  "assemble (HEL-373 5.1 columnStats owner-scoping)" should {
    "never surface another user's columnStats" in {
      val aSource   = createSource(userA, "colstats-scoped-a-source")
      val aPipeline = createPipeline(userA, aSource.id, "colstats-scoped-a-pipeline", "colstats-scoped-a-output")
      setDataTypeFields(aPipeline.outputId, Vector(DataField("name", "Name", "string", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(aPipeline.id, None, Seq(JsObject("name" -> JsString("secret-a"))), explicitRootId = None))

      val bSource   = createSource(userB, "colstats-scoped-b-source")
      val bPipeline = createPipeline(userB, bSource.id, "colstats-scoped-b-pipeline", "colstats-scoped-b-output")
      setDataTypeFields(bPipeline.outputId, Vector(DataField("name", "Name", "string", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(bPipeline.id, None, Seq(JsObject("name" -> JsString("secret-b"))), explicitRootId = None))

      val respB  = await(service.assemble(userB))
      val entryB = respB.dataTypes.find(_.id == bPipeline.outputId).getOrElse(fail("b output DataType missing"))
      entryB.columnStats("name").exampleValues shouldBe Vector(JsString("secret-b"))

      respB.dataTypes.exists(_.id == aPipeline.outputId) shouldBe false
      respB.dataTypes.flatMap(_.columnStats.values).flatMap(_.exampleValues) should not contain JsString("secret-a")
    }
  }
}
