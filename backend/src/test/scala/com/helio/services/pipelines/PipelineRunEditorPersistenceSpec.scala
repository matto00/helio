package com.helio.services.pipelines

import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.spark.PipelineRunCache
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import java.nio.file.Paths
import java.sql.DriverManager
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future, Promise}
import scala.util.{Failure, Success}

/** HEL-1492: an editor grantee's run is recorded exactly like the owner's (run row, assertions, `last_run_*`,
 *  retention), counted against the pipeline OWNER's concurrency budget, and attributed to the triggering user.
 *
 *  Runs as a non-superuser NOBYPASSRLS app role (shape copied from `V100ZeroRootGuardNonSuperuserSpec`) so RLS
 *  applies exactly as in production; a superuser pool would make the owner-only write filters look like the only
 *  barrier. Seeding and measuring use the privileged pool. */
class PipelineRunEditorPersistenceSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with PipelineRunEditorPersistenceSupport {


  "an editor grantee's REAL run" should {

    "write a succeeded run row with row_count and assertion rows, and update last_run_*" in {
      val p = seedPipelineId(); val ed = seedEditor(p)
      val r = await(service(roomy).submit(p, isDry = false, ed))
      r.isRight shouldBe true
      runs(p) shouldBe Vector(RunRow("succeeded", Some(2), None))
      assertionRows(p) shouldBe 1
      val lr = lastRun(p)
      lr.status shouldBe Some("succeeded")
      lr.at should not be None
      lr.rowCount shouldBe Some(2L)
      lr.truncated shouldBe Some(false)
    }

    "write a failed run row and failed last_run_* when execution fails" in {
      val p = seedPipelineId(); val ed = seedEditor(p)
      val r = await(service(roomy, new ScriptedBackend(failWith = Some(new RuntimeException("boom")))).submit(p, isDry = false, ed))
      r.isLeft shouldBe true
      val rs = runs(p)
      rs.map(_.status) shouldBe Vector("failed")
      rs.head.errorLog should not be None
      lastRun(p).status shouldBe Some("failed")
    }

    "write a failed run row with the blocked summary, its assertion rows and failed last_run_* when an error assertion blocks it" in {
      val p = seedPipelineId(blockRule); val ed = seedEditor(p)
      val r = await(service(roomy).submit(p, isDry = false, ed))
      r.toOption.get.blocked shouldBe true
      val rs = runs(p)
      rs.map(_.status) shouldBe Vector("failed")
      rs.head.errorLog.getOrElse("") should startWith("Run blocked")
      assertionRows(p) shouldBe 1
      lastRun(p).status shouldBe Some("failed")
    }

    "reach terminal failed in pipeline_runs and last_run_* when the write-back returns Left" in {
      // Target declares no columns, so the source's `name` column is undeclared: the write-back yields a Left.
      val (p, _) = seedPipeline(writeBackColumns = Some("""{"columns":[],"rows":[]}"""))
      val ed = seedEditor(p)
      val r = await(service(roomy).submit(p, isDry = false, ed))
      r.isLeft shouldBe true
      val rs = runs(p)
      rs.map(_.status) shouldBe Vector("failed")
      rs.head.errorLog.getOrElse("") should include("upsertsource")
      assertionRows(p) shouldBe 1
      lastRun(p).status shouldBe Some("failed")
    }

    "reach terminal failed in pipeline_runs and last_run_* when the write-back throws" in {
      import PostgresProfile.api._
      val (p, target) = seedPipeline(writeBackColumns = Some("""{"columns":[{"name":"name","type":"string"},{"name":"score","type":"double"}],"rows":[]}"""))
      val tid = target.get
      val trg = s"hel1492_fail_rows_${tid.replace("-", "")}"
      val fn  = s"CREATE OR REPLACE FUNCTION $trg() RETURNS trigger AS $$f$$ BEGIN IF NEW.data_source_id = '$tid' THEN RAISE EXCEPTION 'hel1492 test: row write refused'; END IF; RETURN NEW; END $$f$$ LANGUAGE plpgsql"
      await(appDb.run(sqlu"#$fn"))
      await(appDb.run(sqlu"#${s"CREATE TRIGGER $trg BEFORE INSERT ON dataset_rows FOR EACH ROW EXECUTE FUNCTION $trg()"}"))
      try {
        val ed = seedEditor(p)
        val r  = Await.ready(service(roomy).submit(p, isDry = false, ed), 30.seconds)
        r.value.get match {
          case Failure(_) => succeed
          case Success(v) => fail(s"submit should fail with the write-back exception, got $v")
        }
        runs(p).map(_.status) shouldBe Vector("failed")
        assertionRows(p) shouldBe 1
        lastRun(p).status shouldBe Some("failed")
      } finally {
        await(appDb.run(sqlu"#${s"DROP TRIGGER IF EXISTS $trg ON dataset_rows"}"))
        await(appDb.run(sqlu"#${s"DROP FUNCTION IF EXISTS $trg()"}"))
      }
    }

    "prune runs older than 24h to the newest 10 after an editor run, and keep the editor's own (retention applies to editors)" in {
      import PostgresProfile.api._
      val p = seedPipelineId(); val ed = seedEditor(p)
      // HEL-1578 (keep-24h): runs inside the last 24h are spared, so the pruning is proven on 12 runs from 3 days ago.
      (1 to 12).foreach { i =>
        priv(sqlu"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, completed_at, row_count)
                    VALUES (${UUID.randomUUID().toString}, ${p.value}, 'succeeded', now() - interval '3 days' + ${i} * interval '1 minute',
                            now() - interval '3 days' + ${i} * interval '1 minute', 1)""")
      }
      await(service(roomy).submit(p, isDry = false, ed)).isRight shouldBe true
      runs(p).map(_.status) shouldBe Vector.fill(10)("succeeded")
    }

    "keep every editor run inside the last 24h (keep-24h)" in {
      val p = seedPipelineId(); val ed = seedEditor(p)
      val svc = service(roomy)
      (1 to 11).foreach(_ => await(svc.submit(p, isDry = false, ed)).isRight shouldBe true)
      runs(p).map(_.status) shouldBe Vector.fill(11)("succeeded")
    }
  }

  "an editor grantee's DRY run" should {

    "write a dry_run row and its assertion rows and leave last_run_* untouched" in {
      val p = seedPipelineId(); val ed = seedEditor(p)
      await(service(roomy).submit(p, isDry = true, ed)).isRight shouldBe true
      runs(p) shouldBe Vector(RunRow("dry_run", Some(2), None))
      assertionRows(p) shouldBe 1
      lastRun(p) shouldBe LastRun(None, None, None, None)
    }

    "keep exactly 10 dry_run rows after 11 editor dry runs" in {
      val p = seedPipelineId(); val ed = seedEditor(p)
      val svc = service(roomy)
      (1 to 11).foreach(_ => await(svc.submit(p, isDry = true, ed)).isRight shouldBe true)
      runs(p).map(_.status) shouldBe Vector.fill(10)("dry_run")
    }

    "not be counted against the concurrency cap" in {
      val p = seedPipelineId(); val ed = seedEditor(p)
      val svc = service(PipelineRunGuardConfig(1000, 3600, 1, 15, 1000))
      await(svc.submit(p, isDry = true, ed)).isRight shouldBe true
      await(svc.submit(p, isDry = true, ed)).isRight shouldBe true
    }
  }

  "the HEL-505 concurrency cap" should {

    "reject an editor's real submit 429 without executing when the pipeline OWNER is at the cap" in {
      import PostgresProfile.api._
      val (_, pipelines) = freshOwnerPipelines(2)
      val Vector(p, other) = pipelines // same owner, two pipelines
      val ed = seedEditor(p)
      priv(sqlu"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at)
                  VALUES (${UUID.randomUUID().toString}, ${other.value}, 'queued', now())""")
      val backend = new ScriptedBackend()
      val r = await(service(PipelineRunGuardConfig(1000, 3600, 1, 15, 1000), backend).submit(p, isDry = false, ed))
      isTooMany(r) shouldBe true
      r.left.toOption.get.asInstanceOf[ServiceError.TooManyRequests].retryAfterSeconds shouldBe 15L
      backend.executions.get shouldBe 0
      runs(p) shouldBe empty
    }

    "occupy one of the OWNER's slots while an editor run is in flight (owner's next submit is 429 at cap 1)" in {
      val (cappedOwner, pipelines) = freshOwnerPipelines(2)
      val Vector(p, other) = pipelines
      val ed = seedEditor(p)
      val gate    = Promise[Unit]()
      val entered = Promise[Unit]()
      val cfg     = PipelineRunGuardConfig(1000, 3600, 1, 15, 1000)
      val editorRun = service(cfg, new ScriptedBackend(gate = Some(gate.future), entered = Some(entered))).submit(p, isDry = false, ed)
      await(entered.future)
      val ownerBackend = new ScriptedBackend()
      val ownerSubmit  = await(service(cfg, ownerBackend).submit(other, isDry = false, cappedOwner))
      gate.success(())
      await(editorRun).isRight shouldBe true
      isTooMany(ownerSubmit) shouldBe true
      ownerBackend.executions.get shouldBe 0
      runs(p).map(_.status) shouldBe Vector("succeeded")
    }
  }

  "viewer and non-grantee submits" should {
    "write nothing (viewer 403, non-grantee 404)" in {
      val p = seedPipelineId()
      val viewer = grant(p, "viewer")
      val stranger = AuthenticatedUser(UserId(seedUser()))
      val svc = service(roomy)
      await(svc.submit(p, isDry = false, viewer)) shouldBe Left(ServiceError.Forbidden("Forbidden"))
      await(svc.submit(p, isDry = true, viewer)) shouldBe Left(ServiceError.Forbidden("Forbidden"))
      await(svc.submit(p, isDry = false, stranger)).left.toOption.exists(_.isInstanceOf[ServiceError.NotFound]) shouldBe true
      runs(p) shouldBe empty
      lastRun(p) shouldBe LastRun(None, None, None, None)
    }
  }

  "run attribution (triggered_by_user_id)" should {

    def triggeredBy(p: PipelineId): Vector[Option[String]] = {
      import PostgresProfile.api._
      priv(sql"SELECT triggered_by_user_id::text FROM pipeline_runs WHERE pipeline_id = ${p.value} ORDER BY started_at".as[Option[String]]).toVector
    }

    "record the submitting user on an owner's real run, an editor's real run, an editor's dry run and a scheduled run" in {
      val p = seedPipelineId(); val ed = seedEditor(p)
      val svc = service(roomy)
      await(svc.submit(p, isDry = false, owner)).isRight shouldBe true
      await(svc.submit(p, isDry = false, ed)).isRight shouldBe true
      await(svc.submit(p, isDry = true, ed)).isRight shouldBe true
      await(svc.submit(p, isDry = false, owner, triggerSource = TriggerSource.Scheduled)).isRight shouldBe true
      triggeredBy(p) shouldBe Vector(Some(owner.id.value), Some(ed.id.value), Some(ed.id.value), Some(owner.id.value))
    }

    "record the submitting user on a run recorded as unrunnable" in {
      val p = seedPipelineId()
      await(service(roomy).recordUnrunnable(p, "cannot run", owner))
      triggeredBy(p) shouldBe Vector(Some(owner.id.value))
    }
  }

  "the grantee admission insert (insertGranteeRunIfUnderOwnerCap)" should {
    import PipelineRunRepository.ConcurrencyCapResult

    def admit(p: PipelineId, who: AuthenticatedUser, max: Int = 1000): ConcurrencyCapResult =
      await(runRepo.insertGranteeRunIfUnderOwnerCap(PipelineRunId(UUID.randomUUID().toString), p, Instant.now(), who, "manual", None, max, Some(who.id.value)))

    "admit an editor and write the row on the owner's pipeline" in {
      val p = seedPipelineId(); val ed = seedEditor(p)
      admit(p, ed) shouldBe ConcurrencyCapResult.Inserted
      runs(p).map(_.status) shouldBe Vector("queued")
    }

    "answer NotAuthorized and write nothing for a viewer, a non-grantee and a grant revoked since submit's check" in {
      import PostgresProfile.api._
      val p = seedPipelineId()
      val viewer   = grant(p, "viewer")
      val stranger = AuthenticatedUser(UserId(seedUser()))
      val revoked  = seedEditor(p)
      priv(sqlu"DELETE FROM resource_permissions WHERE resource_type = 'pipeline' AND resource_id = ${p.value} AND grantee_id = ${revoked.id.value}::uuid")
      admit(p, viewer) shouldBe ConcurrencyCapResult.NotAuthorized
      admit(p, stranger) shouldBe ConcurrencyCapResult.NotAuthorized
      admit(p, revoked) shouldBe ConcurrencyCapResult.NotAuthorized
      runs(p) shouldBe empty
    }

    "answer PipelineGone (HEL-1503: not NotAuthorized) for a pipeline that no longer exists, on both the grantee and the owner path" in {
      val gone = PipelineId(UUID.randomUUID().toString)
      val ed   = AuthenticatedUser(UserId(seedUser()))
      admit(gone, ed) shouldBe ConcurrencyCapResult.PipelineGone
      await(runRepo.insertRunIfUnderConcurrencyCap(PipelineRunId(UUID.randomUUID().toString), gone, Instant.now(), owner, "manual", None, 5)) shouldBe ConcurrencyCapResult.PipelineGone
    }

    "count against the OWNER's cap, not the submitter's" in {
      val (capOwner, pipelines) = freshOwnerPipelines(1)
      val p = pipelines.head; val ed = seedEditor(p)
      admit(p, ed, max = 1) shouldBe ConcurrencyCapResult.Inserted
      admit(p, ed, max = 1) shouldBe ConcurrencyCapResult.CapExceeded
      await(runRepo.insertRunIfUnderConcurrencyCap(PipelineRunId(UUID.randomUUID().toString), p, Instant.now(), capOwner, "manual", None, 1)) shouldBe ConcurrencyCapResult.CapExceeded
    }

    "take the advisory lock keyed by the pipeline OWNER's id: a held owner-key lock blocks the editor's insert until released" in {
      import PostgresProfile.api._
      val ownerId = seedUser()
      val p  = seedPipelineOwnedBy(ownerId)
      val ed = seedEditor(p)
      val holder = DriverManager.getConnection(url, "helio_migration_test", "test")
      try {
        val st = holder.prepareStatement("SELECT pg_advisory_lock(hashtext(?))")
        st.setString(1, "pipeline-run-concurrency:" + ownerId); st.execute(); st.close()
        val insert = Future(admit(p, ed))
        Thread.sleep(1500)
        withClue("the editor's admission must wait on the owner-keyed lock: ") { insert.isCompleted shouldBe false }
        val un = holder.prepareStatement("SELECT pg_advisory_unlock(hashtext(?))")
        un.setString(1, "pipeline-run-concurrency:" + ownerId); un.execute(); un.close()
        await(insert) shouldBe ConcurrencyCapResult.Inserted
        runs(p).map(_.status) shouldBe Vector("queued")
      } finally holder.close()
    }
  }

  "an admitted editor run whose grant is revoked mid-run" should {

    "still reach terminal succeeded with last_run_* (lifecycle writes never re-authorize), so it cannot hold the owner's slot" in {
      import PostgresProfile.api._
      val p = seedPipelineId(); val ed = seedEditor(p)
      val gate = Promise[Unit](); val entered = Promise[Unit]()
      val run = service(roomy, new ScriptedBackend(gate = Some(gate.future), entered = Some(entered))).submit(p, isDry = false, ed)
      await(entered.future)
      priv(sqlu"DELETE FROM resource_permissions WHERE resource_type = 'pipeline' AND resource_id = ${p.value} AND grantee_id = ${ed.id.value}::uuid")
      gate.success(())
      await(run).isRight shouldBe true
      runs(p).map(_.status) shouldBe Vector("succeeded")
      lastRun(p).status shouldBe Some("succeeded")
    }

    "write no dry_run row for a revoked editor's dry run, and still answer the run (assertions have no parent row)" in {
      import PostgresProfile.api._
      val p = seedPipelineId(); val ed = seedEditor(p)
      val gate = Promise[Unit](); val entered = Promise[Unit]()
      val run = service(roomy, new ScriptedBackend(gate = Some(gate.future), entered = Some(entered))).submit(p, isDry = true, ed)
      await(entered.future)
      priv(sqlu"DELETE FROM resource_permissions WHERE resource_type = 'pipeline' AND resource_id = ${p.value} AND grantee_id = ${ed.id.value}::uuid")
      gate.success(())
      await(run).isRight shouldBe true
      runs(p) shouldBe empty
    }
  }

  "a grant revoked between submit's ACL check and admission" should {

    /** `submit`'s read of the grant is modelled as stale: the repository still reports the editor grant, while the row
     *  has in fact been removed, so only the in-transaction re-authorization can refuse it. */
    final class StaleGrantPipelineRepository extends PipelineRepository(ctx, dsRepo) {
      override def findByIdShared(id: PipelineId, callerOpt: Option[AuthenticatedUser]): Future[Option[Pipeline]] = findByIdInternal(id)
      override def findGrantRole(id: PipelineId, user: AuthenticatedUser): Future[Option[String]] = Future.successful(Some("editor"))
    }

    "be refused 403 without executing or writing anything" in {
      val p = seedPipelineId()
      val formerEditor = AuthenticatedUser(UserId(seedUser())) // never granted: the stale check is the only thing admitting it
      val backend = new ScriptedBackend()
      val svc = new PipelineRunService(
        new StaleGrantPipelineRepository, stepRepo, dsRepo, runRepo, new PipelineRunCache(), registry = null,
        new LocalFileSystem(Paths.get("/")), outputRepo = outRepo, nodeSnapshotRepo = snapRepo,
        pipelineRunGuardRepo = guardRepo, executionBackend = backend, guardConfig = roomy
      )
      await(svc.submit(p, isDry = false, formerEditor)) shouldBe Left(ServiceError.Forbidden("Forbidden"))
      backend.executions.get shouldBe 0
      runs(p) shouldBe empty
      lastRun(p) shouldBe LastRun(None, None, None, None)
    }
  }
}
