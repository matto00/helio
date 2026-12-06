package com.helio.domain.engine

import com.helio.domain.engine.PipelineRowJson.Row
import com.helio.domain.model.{AssertionSink, PipelineId, PipelineRootId, PipelineStepId, TruncationSink}
import com.helio.domain.steps.SecondaryInput
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.testsupport.RunBackendFixture
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.Future

/** HEL-1987 evaluation-1 Phase 2 item 1: a node's secondary loader must never replace a `loadSource` that a context transform set. The draft preview's
 *  stand-in refuses every read ("Draft preview never reads a data source"); the per-node rows hold of a run must not turn it back into a real read. */
class SourceRowsDraftRefusalSpec extends AnyWordSpec with Matchers with RunBackendFixture {

  private val Refusal = "Draft preview never reads a data source"

  private val noStepRepo: PipelineStepRepository = new PipelineStepRepository(null) {
    override def rootIdsOf(pipelineId: PipelineId): Future[Map[PipelineStepId, PipelineRootId]] = Future.successful(Map.empty)
  }

  private val frames: Map[String, Seq[Row]] = Map(RootName -> Seq(Map("k" -> "a")), "other" -> Seq(Map("k" -> "a", "v" -> 1)))

  private def walk(refuse: Boolean) = {
    val engine = engineOver(frames)
    val join   = joinStep("j1", SecondaryInput.Source("other"))
    engine.executeTree(
      Vector((RootName, Seq(Map("k" -> "a")))), Vector(join), noStepRepo, Map(join.id -> PipelineRootId(RootName)), repoOver(frames),
      new AssertionSink, new TruncationSink,
      contextTransform = ctx => if (refuse) ctx.copy(loadSource = _ => Future.failed(new IllegalStateException(Refusal))) else ctx
    )
  }

  "A node's secondary rows unit" should {
    "leave a loadSource that the context transform refuses refusing: the walk fails with the refusal, a source is never read" in {
      val r = awaitRun(walk(refuse = true))
      r.isFailure shouldBe true
      Iterator.iterate[Throwable](r.failed.get)(_.getCause).takeWhile(_ != null).map(_.getMessage).exists(m => m != null && m.contains(Refusal)) shouldBe true
    }

    "still load the secondary through its own unit when no transform replaced loadSource (control)" in {
      awaitRun(walk(refuse = false)).isSuccess shouldBe true
    }
  }
}
