package com.helio.services.pipelines

import com.helio.domain.model.{OutputId, Page, PipelineId}
import com.helio.domain.steps.{PivotConfig, PivotStep}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.NodeSnapshotRepository
import com.helio.testsupport.{RequestCpu, RunServiceHarness, SameHashNames}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2234 R1 and R2, at SERVICE level (the design's allowed fallback). The run rate limit is not the reason (the default is 10 runs per window, which admits four); the HTTP layer does not touch the
 *  rows either (`RunResultResponse` is written as it is). The reason is cost and noise: a route run adds source seeding through the API and the HTTP encode of 16,000 columns to a measurement of
 *  the code after the step; the static payload caps for a 16,000-row source were not checked, so no claim is made about them: one real run of a pivot whose 16,000 values share one hash code (pivot, the engine's row-size check, the snapshot write conversion), and
 *  the read of that Output's rows (`OutputRowReads`, which orders every row). Each timed run asserts, INSIDE the timed block, that it succeeded and wrote its single 16,000-column
 *  row, so a refusal can never pass as cheap. The allowance is a share of one hashed map of the pivot's column names measured in the same run. */
class WideRowRunSameHashSpec extends AnyWordSpec with Matchers with RunServiceHarness {

  private val same     = SameHashNames.sameHash(RequestCpu.Probe)
  private val plain    = SameHashNames.plain(RequestCpu.Probe)
  private val colNames = same.map(n => s"v_$n")

  private def pivotPipeline(values: Seq[String]): (PipelineId, OutputId) = {
    val pid   = seedPipeline(seedCsvSource(values.size, 2, (r, c) => if (c == 0) values(r) else "1", header = Some(Vector("k", "v"))))
    val step  = addStep(pid, PivotStep.Kind, PivotConfig(Vector.empty, "k", "v", "sum"))
    (pid, addOutput(pid, step, "wide"))
  }

  private def runSucceeds(pid: PipelineId): Unit = awaitDb(service.submit(pid, isDry = false, owner)) match {
    case Right(r) => withClue("rows written by the run: ") { r.rowCount shouldBe 1; r.blocked shouldBe false }
    case Left(e)  => fail(s"the run was refused: ${e.message.take(200)}")
  }

  private lazy val reads = new OutputRowReads(outputRepo, new NodeSnapshotRepository(new DbContext(db, db)), pipelineRunRepo)

  private def readSucceeds(id: OutputId): Unit = awaitDb(reads.rows(id, Page(0, 10), owner)) match {
    case Right(page) => withClue("rows read: ") { page.items should have size 1; page.items.head.asJsObject.fields should have size RequestCpu.Probe }
    case Left(e)     => fail(s"the read was refused: ${e.message.take(200)}")
  }

  "a pivot run over 16,000 same-hash values" should {
    "R1: add less than one hashed map of its column names to the CPU of the same run over ordinary values" in {
      // Warm-up at the probe's own size on both branches (crowded: LinkedNameMap, tree bins; ordinary), so the timed runs do not pay their JIT.
      val (pid, _)         = pivotPipeline(same)
      val (twinPid, _)     = pivotPipeline(plain)
      runSucceeds(pid); runSucceeds(twinPid)
      // A whole run has a fixed cost (CSV read, snapshot write) that is not the quadratic part, so the probe asserts the EXCESS over the ordinary twin; the allowance is the 0.8 default.
      RequestCpu.excessBelowHashedMap("R1 pivot run, 16,000 same-hash values", colNames)(runSucceeds(twinPid))(runSucceeds(pid))
    }
    "R2: be read back in a fraction of a hashed map of its column names" in {
      val (warmPid, warmOutput) = pivotPipeline(same) // crowded warm-up, run and read
      val (warmTwin, warmTwinOutput) = pivotPipeline(plain)
      runSucceeds(warmPid); runSucceeds(warmTwin)
      readSucceeds(warmOutput); readSucceeds(warmTwinOutput)
      val (pid, outputId)          = pivotPipeline(same)
      val (twinPid, twinOutputId)  = pivotPipeline(plain)
      runSucceeds(pid); runSucceeds(twinPid)
      // The read has a fixed cost of its own, which is not what is under test: the same read over ordinary names pays it too, so the probe asserts the
      // EXCESS over that twin. A map built over the names adds a whole map or more.
      RequestCpu.excessBelowHashedMap("R2 Output rows read, 16,000 same-hash columns", colNames, 0.5)(readSucceeds(twinOutputId))(readSucceeds(outputId))
    }
    "control: the same run and read over ordinary values" in {
      val (warmPid, warmOutput) = pivotPipeline(plain) // its own warm-up: the control no longer relies on the earlier tests having run
      runSucceeds(warmPid)
      readSucceeds(warmOutput)
      val (pid, outputId) = pivotPipeline(plain)
      RequestCpu.belowHashedMap("R1 control, pivot run over 16,000 ordinary values", colNames)(runSucceeds(pid))
      RequestCpu.belowHashedMap("R2 control, Output rows read over 16,000 ordinary columns", colNames)(readSucceeds(outputId))
    }
  }
}
