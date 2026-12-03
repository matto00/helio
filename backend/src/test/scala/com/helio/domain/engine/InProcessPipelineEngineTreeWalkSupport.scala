package com.helio.domain.engine

import com.helio.domain.model.{AssertionSink, PipelineId, PipelineRootId, PipelineStep, PipelineStepId, TruncationSink}
import com.helio.domain.steps.{RenameConfig, RenameStep}
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem

import java.nio.file.Paths
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext}

/** The engine, repositories and step builders shared by the InProcessPipelineEngine tree-walk specs. */
trait InProcessPipelineEngineTreeWalkSupport {

  protected implicit val ec: ExecutionContext = ExecutionContext.global
  protected val fileSystem = new LocalFileSystem(Paths.get("/"))
  protected val engine     = new InProcessPipelineEngine(fileSystem)
  protected val stepRepo   = new PipelineStepRepository(null)(ec)
  protected val dsRepo     = new DataSourceRepository(null)(ec)
  protected val pipelineId = PipelineId("pipe-tree")
  protected val now        = Instant.now()

  protected def rename(id: String, from: String, to: String, position: Int, parent: Option[String] = None, enabled: Boolean = true): RenameStep =
    RenameStep(PipelineStepId(id), pipelineId, position, RenameConfig(Map(from -> to)), now, now, parent.map(PipelineStepId(_)), enabled)

  // HEL-913: this spec's fixtures are all single-root pipelines -- every parentless step is
  // attached to the SAME synthetic root id.
  protected val onlyRootId = PipelineRootId(pipelineId.value)

  protected def run(steps: Vector[PipelineStep], rows: Seq[Map[String, Any]] = Seq(Map("name" -> "alice"), Map("name" -> "bob"))) = {
    val rootIdOfStep = steps.filter(_.parentStepId.isEmpty).map(_.id -> onlyRootId).toMap
    Await.result(
      engine.executeTree(Vector((pipelineId.value, rows)), steps, stepRepo, rootIdOfStep, dsRepo, new AssertionSink, new TruncationSink),
      5.seconds
    )
  }
}
