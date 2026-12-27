package com.helio.services.pipelines

import com.helio.api.protocols.sources.SnowflakeConfigCodec
import com.helio.domain.connectors.SnowflakeDriverSupport
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.model._
import com.helio.domain.steps.{ComputeConfig, ComputeStep}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.testsupport.RunServiceHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID

/** HEL-542 task 4.10: a pipeline with a step and an Output over a `snowflake` source, run through `PipelineRunService` against the loopback fake. */
class SnowflakePipelineRunSpec extends AnyWordSpec with Matchers with RunServiceHarness with SnowflakeDriverSupport {

  private lazy val driver = new TestDriver()

  override protected def engineOver(fileSystem: LocalFileSystem): InProcessPipelineEngine =
    new InProcessPipelineEngine(fileSystem, snowflake = driver)(harnessEc)

  private def seedSnowflakeSource(): String = {
    val dsId   = UUID.randomUUID().toString
    val config = SnowflakeConfigCodec.encode(cfg())
    awaitDb(db.run(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($dsId, 'warehouse', 'snowflake', $config, $ownerId, now(), now())"""
    ))
    dsId
  }

  "a run over a snowflake source" should {
    "write the rows of the query through the steps into the Output's snapshot" in {
      reset(standard(s => result(s.handle, rows = someRows(0, 40))))
      val pid  = seedPipeline(seedSnowflakeSource())
      val step = addStep(pid, ComputeStep.Kind, ComputeConfig("label", "concat($NAME, $ID)", None))
      addOutput(pid, step, "labels")

      val run = awaitDb(service.submit(pid, isDry = false, owner)).toOption.get
      run.rowCount shouldBe 40
      nodeSnapshotRows(pid, step) shouldBe 40
      submits.map(_.statement.take(7)) shouldBe List("EXPLAIN", "SELECT ")
      seenList.flatMap(_.problem) shouldBe empty
    }

    "fail the run with Snowflake's refusal and write nothing" in {
      reset(standard(s => failure(422, "002003", "Object 'T' does not exist or not authorized.", s.handle)))
      val pid  = seedPipeline(seedSnowflakeSource())
      val step = addStep(pid, ComputeStep.Kind, ComputeConfig("label", "concat($NAME, $ID)", None))
      addOutput(pid, step, "labels")

      awaitDb(service.submit(pid, isDry = false, owner)).isLeft shouldBe true
      nodeSnapshotCount(pid) shouldBe 0
      cancels shouldBe empty
    }
  }
}
