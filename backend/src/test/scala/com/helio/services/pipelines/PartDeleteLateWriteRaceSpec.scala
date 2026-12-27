package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.services.pipelines.draft.{DraftHookPoint, DraftSaveHooks}
import com.helio.testsupport.{DraftSaveHarness, PartDeleteRaceSupport}
import slick.dbio.DBIO
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.Await
import scala.concurrent.ExecutionContext.parasitic
import scala.concurrent.duration._

/** HEL-2272: a run or a backfill that is still writing must not leave saved rows of a node a delete emptied, nor lose the
 *  rows of a node that keeps an Output. Every case decides on the `node_snapshots` count after both sides finished; that the
 *  second side waited, and that the writer succeeded, are checked after it. See [[PartDeleteRaceSupport]] for the harness. */
class PartDeleteLateWriteRaceSpec extends PartDeleteRaceSupport {

  private def noRowsLeft(fx: Fx, delete: Delete, outcome: Outcome): Unit = {
    withClue(s"delete failed: ${outcome.delete}; ")(outcome.delete.isSuccess shouldBe true)
    withClue("saved rows left under the deleted step: ")(stepRows(fx) shouldBe 0)
    if (delete.emptiesRoot) withClue("saved rows left under the deleted root: ")(root1Rows(fx) shouldBe 0)
    withClue("the second side must wait for the first: ")(outcome.secondWaited shouldBe true)
    withClue(s"the writer must not fail: ${outcome.writer}; ")(writerSucceeded(outcome.writer) shouldBe true)
  }

  Seq[(String, Writer)]("a run" -> RunWriter, "an Output backfill" -> BackfillWriter).foreach { case (name, writer) =>
    deletes.foreach { delete =>
      s"$name racing a ${delete.label}" should {
        "leave no saved rows when the write commits first" in {
          val fx = seedFx()
          noRowsLeft(fx, delete, writeFirst(writer, fx, delete))
        }

        "leave no saved rows when the delete commits first" in {
          val fx = seedFx()
          noRowsLeft(fx, delete, deleteFirst(writer, fx, delete))
        }
      }
    }
  }

  "an Output delete that leaves a second Output on the node" should {
    def twoOnStep(): (Fx, String) = {
      val fx = seedFx()
      (fx, seedOutput(owner, fx.p.pipelineId, None, Some(fx.stepA)))
    }

    "let the run write the node's rows, with history for the remaining Output only" in {
      val (fx, second) = twoOnStep()
      val outcome      = deleteFirst(RunWriter, fx, outputDelete)
      withClue("saved rows of the node that keeps an Output: ")(stepRows(fx) shouldBe 2)
      historyOf(second) shouldBe 1
      historyOf(fx.outA) shouldBe 0
      writerSucceeded(outcome.writer) shouldBe true
    }

    "let the backfill write the node's rows" in {
      val (fx, _) = twoOnStep()
      deleteFirst(BackfillWriter, fx, outputDelete)
      withClue("saved rows of the node that keeps an Output: ")(stepRows(fx) shouldBe 2)
    }
  }

  // The save picks its pipeline-row lock from the plan it made before locking, and never upgrades it: a plan that removes
  // something only once the locks are held is refused. Staged by deleting a step, reading the draft that omits it against
  // the state that still had it, and putting the step back as the save's transaction begins.
  "a draft save whose plan removes something only under the locks" should {
    "answer PATCH_SET_STALE and write nothing" in {
      val fx     = seedFx()
      val extra  = newId()
      val insert = s"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
                      |VALUES ('$extra', '${fx.p.pipelineId}', 0, 'limit', '{"count":1}', true, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z', NULL, '${fx.p.root2}')""".stripMargin
      superExec(insert)
      val request = draftWithout(fx, Set(extra), Set.empty)
      superExec(s"DELETE FROM pipeline_steps WHERE id = '$extra'")
      val hooks = new DraftSaveHooks {
        def at(point: DraftHookPoint): DBIO[Unit] =
          if (point == DraftHookPoint.Begin) sqlu"#$insert".map(_ => ())(parasitic) else DBIO.successful(())
        override def failed(ex: Throwable): Unit = ()
      }
      val result = Await.result(new DraftSaveHarness(deleterCtx, hooks = hooks).service.save(fx.id, request, user), 30.seconds)
      withClue(s"$result: ")(result.left.exists(_.isInstanceOf[ServiceError.PatchSetStale]) shouldBe true)
    }
  }

  "a draft save that removes nothing" should {
    // A backfill, not a run: a run's history insert key-shares the node's Outputs, which the save's Outputs lock waits for
    // whatever its pipeline-row lock is. A backfill holds only the pipeline row.
    "not wait at the pipeline row for a write of a node's rows" in {
      val fx   = seedFx()
      val noop = Delete("save that removes nothing", f => {
        val request = draftWithout(f, Set.empty, Set.empty)
        () => deleter.service.save(f.id, request, user).map(r => r.fold(e => throw new AssertionError(s"save refused: $e"), identity))
      }, emptiesRoot = false)
      val outcome = writeFirst(BackfillWriter, fx, noop)
      outcome.delete.isSuccess shouldBe true
      withClue("the save must not wait for the write: ")(outcome.secondWaited shouldBe false)
      stepRows(fx) shouldBe 2
    }
  }
}
