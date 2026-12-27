package com.helio.services.pipelines

import com.helio.domain.model.Page
import com.helio.domain.steps.LimitConfig
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{NodePayloadHistoryRepository, NodeSnapshotRepository}
import com.helio.testsupport.RunServiceHarness
import com.helio.testsupport.StorableValues._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-2270: rows a source read hands over with U+FFFF in a value and a field name are saved by a run and read back
 *  unchanged, from the snapshot, the Output's pages and a stored payload. */
class RunStoredCharacterSpec extends AnyWordSpec with Matchers with RunServiceHarness {

  private val cellText  = s"x${RawChar}y"
  private val fieldName = s"n$RawChar"

  private def repo = new NodeSnapshotRepository(new DbContext(db, db))

  "a run over a source holding U+FFFF" should {
    "succeed and hand the value and the name back unchanged" in {
      val source = seedCsvSource(1, 2, (_, c) => if (c == 0) cellText else "b", header = Some(Vector(fieldName, "other")))
      val pid    = seedPipeline(source)
      val step   = addStep(pid, "limit", LimitConfig(10))
      addOutput(pid, step, "out")
      awaitDb(service.submit(pid, isDry = false, owner)).map(_ => ()) shouldBe Right(())

      val rows = awaitDb(repo.listRows(pid.value, Some(step.id.value), explicitRootId = None))
      rows.map(_.fields(fieldName)) shouldBe Vector(JsString(cellText))
      awaitDb(repo.listRowsPaged(pid.value, Some(step.id.value), Page(0, 10), explicitRootId = None)).items shouldBe rows
      awaitDb(repo.listFieldCells(pid.value, Some(step.id.value), None, fieldName, None)) shouldBe Vector(JsObject(fieldName -> JsString(cellText)))
    }

    "read a dataset row stored before writes were checked" in {
      val source = seedDatasetSource(Vector("note"), Vector(Vector(cellText)))
      val pid    = seedPipeline(source)
      val step   = addStep(pid, "limit", LimitConfig(10))
      addOutput(pid, step, "out")
      awaitDb(service.submit(pid, isDry = false, owner)).map(_ => ()) shouldBe Right(())
      awaitDb(repo.listRows(pid.value, Some(step.id.value), explicitRootId = None)).map(_.fields("note")) shouldBe Vector(JsString(cellText))
    }

    "read a stored run payload that holds it" in {
      val source  = seedCsvSource(1, 1, (_, _) => "a")
      val pid     = seedPipeline(source)
      val step    = addStep(pid, "limit", LimitConfig(10))
      val id      = UUID.randomUUID()
      val payload = JsArray(JsObject(fieldName -> JsString(cellText))).compactPrint
      awaitDb(db.run(
        sqlu"""INSERT INTO node_payload_history (id, pipeline_id, node_step_id, run_id, trigger_source, captured_at, row_count, byte_size, rows)
               VALUES (${id.toString}::uuid, ${pid.value}, ${step.id.value}, 'r', 'manual', now(), 1, 1, $payload::jsonb)"""
      ))
      val found = awaitDb(new NodePayloadHistoryRepository(new DbContext(db, db)).findById(id))
      found.map(_.rows) shouldBe Some(JsArray(JsObject(fieldName -> JsString(cellText))))
    }
  }
}
