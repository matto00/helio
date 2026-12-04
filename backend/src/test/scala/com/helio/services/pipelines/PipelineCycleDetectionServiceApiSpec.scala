package com.helio.services.pipelines

import com.helio.api.protocols.pipelines._
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.domain.model._
import com.helio.domain.pipelines.PipelineCycleValidator
import com.helio.domain.steps.{UpsertSourceConfig, UpsertTarget}
import com.helio.infrastructure.persistence.pipelines.PipelineCycleGuard
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json.{JsObject, JsString}
import java.sql.Timestamp
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.Future

/** HEL-1974: the concurrent edge-adding and API-level (upsertsource registered) tests of [[PipelineCycleDetectionServiceSpec]];
 *  same subjects, shared setup in [[PipelineCycleDetectionServiceSupport]]. */
class PipelineCycleDetectionServiceApiSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with PipelineCycleDetectionServiceSupport {

  "Concurrent edge-adding writes" should {
    // HEL-1101 skeptic-final-1.md CR3 (round-1 REFUTE): the test above proves the OUTCOME
    // (one succeeds, one is rejected) but two unsynchronized `Future`s could produce that same
    // outcome by ordinary sequential scheduling even with NO lock at all -- it does not prove
    // the lock did any work. This test instead forces GENUINE interleaving: transaction 1 takes
    // the SAME advisory lock key directly and holds it open (via `pg_sleep`) before releasing;
    // transaction 2, started concurrently, can only acquire that lock (and record its own
    // `clock_timestamp()`) AFTER transaction 1's `COMMIT` releases it. Asserting tx2's
    // acquisition time is not earlier than tx1's release time is a direct proof of blocking, not
    // an inference from a pass/fail outcome.
    //
    // Separately (not asserted here, since it requires editing production source under test --
    // recorded as a one-time manual verification instead): temporarily replacing
    // `PipelineCycleGuard.lockAction` with `DBIO.successful(())` and re-running the "serialize
    // two writes..." test above makes it FAIL with `List() had size 0 instead of expected size
    // 1` -- both writes succeed instead of one being rejected -- confirming the lock is
    // load-bearing, not incidental, to that test's outcome.
    // Give-up bound only (C6): the wait ends the moment tx2 is seen blocked.
    val AdvisoryWaiterStateWaitDeadline = 10.seconds

    "the SAME advisory lock key genuinely blocks a second transaction until the first commits" in {
      import PostgresProfile.api._
      val key = PipelineCycleValidator.AdvisoryLockKey

      def acquireHoldRelease(holdSeconds: Double): DBIO[(Timestamp, Timestamp)] =
        for {
          acquiredAt <- sql"select pg_advisory_xact_lock($key)::text".as[String].andThen(sql"select clock_timestamp()".as[Timestamp].head)
          _          <- sql"select pg_sleep($holdSeconds)::text".as[String]
          finalTs    <- sql"select clock_timestamp()".as[Timestamp].head
        } yield (acquiredAt, finalTs)

      // HEL-1341 D2: tx1 is a test-owned raw JDBC transaction that takes the lock and holds it until
      // the test releases it -- no fixed hold, no head start, no wall-clock window to overrun.
      val tx1Conn = embeddedPostgres.getPostgresDatabase.getConnection
      val (tx1ReleasedAt, tx2AcquiredAt) =
        try {
          tx1Conn.setAutoCommit(false)
          val st = tx1Conn.createStatement()
          st.execute(s"select pg_advisory_xact_lock($key)")

          // tx2 starts while tx1 holds the lock -- its own `pg_advisory_xact_lock` call must BLOCK
          // at the database level until tx1's transaction commits.
          val tx2 = db.run(acquireHoldRelease(0.0).transactionally)

          // Mandatory: wait until tx2 is genuinely an ungranted advisory waiter on this key (the
          // key is below 2^32, so classid = key >> 32 = 0 and objid = key & 0xFFFFFFFF; objsubid 1
          // is the bigint-key form), bounded by a state-wait deadline.
          val waiterSql =
            sql"""SELECT count(*) FROM pg_locks
                  WHERE locktype = 'advisory' AND NOT granted AND objsubid = 1
                    AND classid = (#$key::bigint >> 32)::oid
                    AND objid = (#$key::bigint & x'FFFFFFFF'::bigint)::oid""".as[Int].head
          val deadline = System.nanoTime() + AdvisoryWaiterStateWaitDeadline.toNanos
          var waiting = false
          while (!waiting && System.nanoTime() < deadline) {
            waiting = await(db.run(waiterSql)) >= 1
            if (!waiting) Thread.onSpinWait()
          }
          withClue("tx2 never appeared as an ungranted advisory waiter on the cycle-validator key: ") {
            waiting shouldBe true
          }

          // Only now record tx1's release instant and commit.
          val rs = st.executeQuery("select clock_timestamp()")
          rs.next() shouldBe true
          val releasedAt = rs.getTimestamp(1)
          tx1Conn.commit()
          (releasedAt, await(tx2)._1)
        } finally tx1Conn.close()

      // tx2 could only have ACQUIRED the lock after tx1's transaction ended (COMMIT releases an
      // xact-scoped advisory lock) -- i.e. tx2's acquisition timestamp must not precede tx1's
      // release timestamp. Without real blocking, tx2 would have acquired the (unheld) lock
      // before tx1 released it -- this assertion would then fail.
      tx2AcquiredAt.getTime should be >= tx1ReleasedAt.getTime
    }
  }

  // ── HEL-1100 task 3.9: API-LEVEL cycle rejection now that `upsertsource` is registered ──
  //
  // Every fixture ABOVE this point predates HEL-1100 and deliberately bypasses
  // `PipelineStepKind.All`/the real HTTP-shaped API via the repository test-seam (see this
  // file's own top-of-file scaladoc) -- `upsertsource` was unregistered when HEL-1101 shipped.
  // These new cases exercise the REAL `PipelineService.create`/`addStep` entry points directly,
  // proving the cycle guard rejects a real caller-facing request, not just an internal DBIO
  // composition. NOTE (files-modified.md records this as a known gap): `updateStep`/pipeline
  // import/duplicate/proposal-apply are NOT covered here to the full extent tasks.md 3.9
  // describes -- update/duplicate/import/proposal-apply reach the SAME
  // `cycleCheckForUpsertAction` call sites already proven above at the repository seam, but a
  // dedicated API-level test for each of those four remaining paths is left for a follow-up.
  "PipelineService.create / addStep (API-level, upsertsource now registered, HEL-1100 task 3.9)" should {
    "reject a create() request whose roots + upsertsource step targeting one of those SAME roots form a direct self-cycle" in {
      val owner = newUser()
      val s     = newSource(owner, "api-cr-self-cycle-s")
      val req = CreatePipelineRequest(
        name  = "api-cr-self-cycle",
        roots = Vector(CreatePipelineRootRequest(sourceId = Some(s.value))),
        steps = Vector(CreatePipelineTransactionalStepRequest(
          "s1", "upsertsource",
          JsObject(
            "target" -> JsObject("kind" -> JsString("existingSource"), "dataSourceId" -> JsString(s.value)),
            "mode"   -> JsString("append")
          )
        ))
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]

      val summaries = await(pipelineRepo.listSummaries(owner, None))
      summaries.map(_.name) should not contain "api-cr-self-cycle"
    }

    "reject an addStep() call whose upsertsource target closes a cycle with this pipeline's own reads" in {
      val owner = newUser()
      val s1    = newSource(owner, "api-as-s1")
      val s2    = newSource(owner, "api-as-s2")
      val req = CreatePipelineRequest(name = "api-as-pipe", roots = Vector(CreatePipelineRootRequest(sourceId = Some(s1.value))))
      val pid = PipelineId(await(service.create(req, owner)).getOrElse(fail("expected Right")).id)
      // A different, already-persisted pipeline writes s1 from a read of s2 -- closing edge.
      seedWriterPipeline(owner, s2, s1, "api-as-other-writer")

      val addReq = CreatePipelineStepRequest(
        `type` = "upsertsource",
        config = JsObject(
          "target" -> JsObject("kind" -> JsString("existingSource"), "dataSourceId" -> JsString(s2.value)),
          "mode"   -> JsString("append")
        )
      )
      val result = await(service.addStep(pid, addReq, owner))
      result shouldBe a[Left[_, _]]

      await(pipelineStepRepo.listByPipelineInternal(pid)) shouldBe empty
    }

    "accept an addStep() call whose upsertsource target closes no cycle" in {
      val owner = newUser()
      val s1    = newSource(owner, "api-as-clean-s1")
      val target = newSource(owner, "api-as-clean-target")
      val req = CreatePipelineRequest(name = "api-as-clean-pipe", roots = Vector(CreatePipelineRootRequest(sourceId = Some(s1.value))))
      val pid = PipelineId(await(service.create(req, owner)).getOrElse(fail("expected Right")).id)

      val addReq = CreatePipelineStepRequest(
        `type` = "upsertsource",
        config = JsObject(
          "target" -> JsObject("kind" -> JsString("existingSource"), "dataSourceId" -> JsString(target.value)),
          "mode"   -> JsString("append")
        )
      )
      val result = await(service.addStep(pid, addReq, owner))
      result shouldBe a[Right[_, _]]
    }

    "reject an addStep() call whose upsertsource target is this SAME pipeline's own root (direct self-cycle)" in {
      val owner = newUser()
      val s     = newSource(owner, "api-as-direct-s")
      val req = CreatePipelineRequest(name = "api-as-direct-pipe", roots = Vector(CreatePipelineRootRequest(sourceId = Some(s.value))))
      val pid = PipelineId(await(service.create(req, owner)).getOrElse(fail("expected Right")).id)

      val addReq = CreatePipelineStepRequest(
        `type` = "upsertsource",
        config = JsObject(
          "target" -> JsObject("kind" -> JsString("existingSource"), "dataSourceId" -> JsString(s.value)),
          "mode"   -> JsString("append")
        )
      )
      val result = await(service.addStep(pid, addReq, owner))
      result shouldBe a[Left[_, _]]
      await(pipelineStepRepo.listByPipelineInternal(pid)) shouldBe empty
    }
  }

  // ── HEL-1100 evaluation-1.md CR1: updateStep / duplicateStep / proposal-apply at the API level ──

  "PipelineService.updateStep (API-level, upsertsource now registered, HEL-1100 CR1)" should {
    "reject a config update that retargets an upsertsource step into a DIRECT self-cycle" in {
      val owner  = newUser()
      val s      = newSource(owner, "api-us-direct-s")
      val target = newSource(owner, "api-us-direct-target")
      val req = CreatePipelineRequest(name = "api-us-direct-pipe", roots = Vector(CreatePipelineRootRequest(sourceId = Some(s.value))))
      val pid = PipelineId(await(service.create(req, owner)).getOrElse(fail("expected Right")).id)
      val addReq = CreatePipelineStepRequest(
        `type` = "upsertsource",
        config = JsObject(
          "target" -> JsObject("kind" -> JsString("existingSource"), "dataSourceId" -> JsString(target.value)),
          "mode"   -> JsString("append")
        )
      )
      val step = await(service.addStep(pid, addReq, owner)).getOrElse(fail("expected Right"))

      // Retarget the step at the pipeline's OWN root source -- a direct self-cycle.
      val updateReq = UpdatePipelineStepRequest(
        `type`  = None,
        config  = Some(JsObject(
          "target" -> JsObject("kind" -> JsString("existingSource"), "dataSourceId" -> JsString(s.value)),
          "mode"   -> JsString("append")
        )),
        position = None
      )
      val result = await(service.updateStep(PipelineStepId(step.id), updateReq, owner))
      result shouldBe a[Left[_, _]]

      // The step's ORIGINAL (pre-update) target is unchanged -- the rejected update never persisted.
      val persisted = await(pipelineStepRepo.findByIdInternal(PipelineStepId(step.id))).getOrElse(fail("step vanished"))
      persisted.configValue.asInstanceOf[UpsertSourceConfig].target shouldBe UpsertTarget.ExistingSource(target.value)
    }

    "reject a config update that retargets an upsertsource step into a TRANSITIVE cycle (via another pipeline)" in {
      val owner  = newUser()
      val s1     = newSource(owner, "api-us-trans-s1")
      val s2     = newSource(owner, "api-us-trans-s2")
      val target = newSource(owner, "api-us-trans-target")
      val req = CreatePipelineRequest(name = "api-us-trans-pipe", roots = Vector(CreatePipelineRootRequest(sourceId = Some(s1.value))))
      val pid = PipelineId(await(service.create(req, owner)).getOrElse(fail("expected Right")).id)
      val addReq = CreatePipelineStepRequest(
        `type` = "upsertsource",
        config = JsObject(
          "target" -> JsObject("kind" -> JsString("existingSource"), "dataSourceId" -> JsString(target.value)),
          "mode"   -> JsString("append")
        )
      )
      val step = await(service.addStep(pid, addReq, owner)).getOrElse(fail("expected Right"))
      // Another, already-persisted pipeline reads s2 and writes s1 -- closing edge for a
      // retarget of THIS pipeline's step onto s2 (s1 -> s2 -> s1).
      seedWriterPipeline(owner, s2, s1, "api-us-trans-other-writer")

      val updateReq = UpdatePipelineStepRequest(
        `type` = None,
        config = Some(JsObject(
          "target" -> JsObject("kind" -> JsString("existingSource"), "dataSourceId" -> JsString(s2.value)),
          "mode"   -> JsString("append")
        )),
        position = None
      )
      val result = await(service.updateStep(PipelineStepId(step.id), updateReq, owner))
      result shouldBe a[Left[_, _]]

      val persisted = await(pipelineStepRepo.findByIdInternal(PipelineStepId(step.id))).getOrElse(fail("step vanished"))
      persisted.configValue.asInstanceOf[UpsertSourceConfig].target shouldBe UpsertTarget.ExistingSource(target.value)
    }
  }

  "PipelineService.duplicateStep (API-level, upsertsource now registered, HEL-1100 CR1)" should {
    // `duplicateStep` clones an EXISTING step's config verbatim -- it can only ever re-propose
    // the SAME write edge the original step already carries. To exercise a REAL rejection (not
    // a vacuous re-check of an edge that was already accepted), the original row is seeded via
    // the repository test-seam (raw SQL), simulating data that reached the table before a cycle
    // now exists -- `duplicateStep`'s own fresh cycle check (never skipped, unlike a plain
    // read) must still catch it.
    "reject duplicating an upsertsource step whose target is this SAME pipeline's own root (direct self-cycle)" in {
      val owner = newUser()
      val s     = newSource(owner, "api-dup-direct-s")
      val req = CreatePipelineRequest(name = "api-dup-direct-pipe", roots = Vector(CreatePipelineRootRequest(sourceId = Some(s.value))))
      val pid = PipelineId(await(service.create(req, owner)).getOrElse(fail("expected Right")).id)

      import PostgresProfile.api._
      val stepId = UUID.randomUUID().toString
      val rootId = await(db.run(sql"select id from pipeline_roots where pipeline_id = ${pid.value} order by position limit 1".as[String].head))
      val configJson = s"""{"target":{"kind":"existingSource","dataSourceId":"${s.value}"},"mode":"append"}"""
      await(db.run(sqlu"""INSERT INTO pipeline_steps
               (id, pipeline_id, position, op, config, created_at, updated_at, root_id)
               VALUES ($stepId, ${pid.value}, 0, 'upsertsource', $configJson::text, now(), now(), $rootId)"""))

      val result = await(service.duplicateStep(PipelineStepId(stepId), owner))
      result shouldBe a[Left[_, _]]

      // Only the original (unchecked, seeded) row exists -- the duplicate never persisted.
      await(pipelineStepRepo.listByPipelineInternal(pid)) should have size 1
    }

    "reject duplicating an upsertsource step whose target closes a TRANSITIVE cycle (via another pipeline)" in {
      val owner = newUser()
      val s1    = newSource(owner, "api-dup-trans-s1")
      val s2    = newSource(owner, "api-dup-trans-s2")
      val req = CreatePipelineRequest(name = "api-dup-trans-pipe", roots = Vector(CreatePipelineRootRequest(sourceId = Some(s1.value))))
      val pid = PipelineId(await(service.create(req, owner)).getOrElse(fail("expected Right")).id)

      import PostgresProfile.api._
      val stepId = UUID.randomUUID().toString
      val rootId = await(db.run(sql"select id from pipeline_roots where pipeline_id = ${pid.value} order by position limit 1".as[String].head))
      val configJson = s"""{"target":{"kind":"existingSource","dataSourceId":"${s2.value}"},"mode":"append"}"""
      await(db.run(sqlu"""INSERT INTO pipeline_steps
               (id, pipeline_id, position, op, config, created_at, updated_at, root_id)
               VALUES ($stepId, ${pid.value}, 0, 'upsertsource', $configJson::text, now(), now(), $rootId)"""))
      // Another, already-persisted pipeline reads s2 and writes s1 -- closing edge, discovered
      // only when `duplicateStep` re-checks the graph fresh.
      seedWriterPipeline(owner, s2, s1, "api-dup-trans-other-writer")

      val result = await(service.duplicateStep(PipelineStepId(stepId), owner))
      result shouldBe a[Left[_, _]]
      await(pipelineStepRepo.listByPipelineInternal(pid)) should have size 1
    }
  }

  "PipelineProposalService.apply (API-level, upsertsource now registered, HEL-1100 CR1)" should {
    def newProposalService(owner: AuthenticatedUser): PipelineProposalService =
      new PipelineProposalService(
        sourceService = null, dataSourceService = null, pipelineService = service,
        pipelineRunService = pipelineRunService, dataSourceRepo = dataSourceRepo, outputRepo = outputRepo, SourceFetchBudget.default()
      )

    "reject a proposal whose roots + upsertsource step form a DIRECT self-cycle" in {
      val owner = newUser()
      val s     = newSource(owner, "api-pa-direct-s")
      val proposalService = newProposalService(owner)
      val proposal = PipelineProposal(
        pipelineName = "api-pa-direct",
        roots = Vector(PipelineProposalSource(
          sourceId = Some(s.value), `type` = None, name = None, csvConfig = None,
          restConfig = None, sqlConfig = None, staticConfig = None
        )),
        steps = Vector(CreatePipelineTransactionalStepRequest(
          "s1", "upsertsource",
          JsObject(
            "target" -> JsObject("kind" -> JsString("existingSource"), "dataSourceId" -> JsString(s.value)),
            "mode"   -> JsString("append")
          )
        ))
      )

      val result = await(proposalService.apply(proposal, owner))
      result shouldBe a[Left[_, _]]

      val summaries = await(pipelineRepo.listSummaries(owner, None))
      summaries.map(_.name) should not contain "api-pa-direct"
    }

    "reject a proposal whose upsertsource step closes a TRANSITIVE cycle (via another pipeline)" in {
      val owner = newUser()
      val s1    = newSource(owner, "api-pa-trans-s1")
      val s2    = newSource(owner, "api-pa-trans-s2")
      seedWriterPipeline(owner, s2, s1, "api-pa-trans-other-writer") // reads s2, writes s1
      val proposalService = newProposalService(owner)
      val proposal = PipelineProposal(
        pipelineName = "api-pa-trans",
        roots = Vector(PipelineProposalSource(
          sourceId = Some(s1.value), `type` = None, name = None, csvConfig = None,
          restConfig = None, sqlConfig = None, staticConfig = None
        )),
        steps = Vector(CreatePipelineTransactionalStepRequest(
          "s1", "upsertsource",
          JsObject(
            "target" -> JsObject("kind" -> JsString("existingSource"), "dataSourceId" -> JsString(s2.value)),
            "mode"   -> JsString("append")
          )
        ))
      )

      val result = await(proposalService.apply(proposal, owner))
      result shouldBe a[Left[_, _]]

      val summaries = await(pipelineRepo.listSummaries(owner, None))
      summaries.map(_.name) should not contain "api-pa-trans"
    }
  }
}
