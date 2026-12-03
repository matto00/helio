package com.helio.domain.steps

import com.helio.domain.engine.{InProcessPipelineEngine, PipelineAnalyzeService, SchemaField, StepExecutionException}
import com.helio.domain.model.PipelineStep
import com.helio.infrastructure.storage.LocalFileSystem
import org.scalatest.Assertions.intercept

import java.nio.file.Paths
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext}

/** The engine, fixture rows and RUN/ANALYZE probes shared by the PipelineStepRequiredConfig specs. */
object PipelineStepRequiredConfigSupport {

  implicit val ec: ExecutionContext = ExecutionContext.global

  val engine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/tmp")))(ec)

  val now = Instant.now()

  val rows: Seq[Map[String, Any]] = Seq(
    Map("id" -> "1", "amount" -> 10, "region" -> "west"),
    Map("id" -> "1", "amount" -> 20, "region" -> "west"),
    Map("id" -> "2", "amount" -> 30, "region" -> "east")
  )

  /** Run one step through the real engine and return the failure reason, or
   *  fail the test if it unexpectedly succeeded. */
  def runFailure(step: PipelineStep): StepExecutionException =
    intercept[StepExecutionException] {
      Await.result(engine.execute(rows, Seq(step), null), 5.seconds)
    }

  def runRows(step: PipelineStep): Seq[Map[String, Any]] =
    Await.result(engine.execute(rows, Seq(step), null), 5.seconds)

  /** The analyze surface's own validation output for one step's raw config. */
  def analyzeError(op: String, config: String): Option[String] =
    PipelineAnalyzeService
      .analyze(
        Vector(PipelineAnalyzeService.PipelineStepInput("step-0", 0, op, config)),
        Vector(SchemaField("id", "string"), SchemaField("amount", "float"), SchemaField("region", "string"))
      )
      .head
      .validationError
}
