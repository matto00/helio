package com.helio.services.pipelines

import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.{PipelineAutoRunDebounceRepository, RearmOutcome}
import com.helio.testsupport.WebhookAutoRunSupport
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.sql.Connection
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.Future
import scala.jdk.CollectionConverters._

/** HEL-604 task 4.6 (design D7a): how a delivery arms the debounce row, one rule at a time. */
class WebhookAutoRunArmSpec extends AnyWordSpec with Matchers with WebhookAutoRunSupport {

  private lazy val repo = plainRepo

  private def arm(pid: PipelineId, owner: UserId, seconds: Long, via: PipelineAutoRunDebounceRepository = repo): Future[Unit] =
    via.armForDelivery(pid, owner, owner, () => at(seconds))

  /** An owner with `n` pipelines over one webhook source. */
  private def seed(n: Int = 1): (UserId, Vector[PipelineId]) = {
    cleanDb()
    val owner  = seedUser()
    val source = seedWebhook(owner)
    owner -> Vector.fill(n)(seedPipeline(owner, source))
  }

  private def claim(seconds: Long): (PipelineId, Instant) = {
    val claimed = await(repo.claimDue(at(seconds), at(seconds - 300)))
    claimed should have size 1
    claimed.head.pipelineId -> claimed.head.claimedAt
  }

  private def rearm(pid: PipelineId, claimedAt: Instant, retryAt: Long, now: Long, max: Int = 10): RearmOutcome =
    await(repo.rearmAfterGuardRejection(pid, claimedAt, at(retryAt), max, at(now)))

  /** Runs `body` while another connection holds what `statement` locked, commits once `body`'s work is waiting on a lock,
   *  and returns the work's result. */
  private def whileHeld[T](statement: String, waiters: Int = 1)(body: => Future[T]): T = {
    val holder: Connection = embeddedPostgres.getPostgresDatabase.getConnection
    try {
      holder.setAutoCommit(false)
      val s = holder.createStatement()
      s.execute(statement)
      val work = body
      val observer = embeddedPostgres.getPostgresDatabase.getConnection
      try {
        def waiting: Int = {
          val rs = observer.createStatement().executeQuery("SELECT count(*) FROM pg_locks WHERE NOT granted")
          rs.next(); rs.getInt(1)
        }
        pollUntil(Instant.now().plusSeconds(10))(waiting >= waiters) shouldBe true
      } finally observer.close()
      holder.commit()
      await(work)
    } finally holder.close()
  }

  private def generation(pid: PipelineId): Long = await(repo.pendingWriteGeneration(pid)).get

  "a delivery every 2 seconds" should {
    "leave runs that become due, 60 seconds apart" in {
      val (owner, Vector(pid)) = seed()
      val due = (0L until 300L by 2L).toVector.flatMap { s =>
        await(arm(pid, owner, s))
        await(repo.claimDue(at(s), at(s - 300))).map { c =>
          insertRun(pid, at(s))
          await(repo.releaseClaim(c.pipelineId, c.claimedAt))
          s
        }
      }
      due shouldBe Vector(6L, 66L, 126L, 186L, 246L)
    }
  }

  "a delivery to an idle source" should {
    "be due after 5 seconds, and fan out 15 seconds apart" in {
      val (owner, pipelines) = seed(4)
      pipelines.foreach(pid => await(arm(pid, owner, 0)))
      pipelines.map(fireAt) shouldBe Vector(at(5), at(20), at(35), at(50))
      all(pipelines.map(row(_).get.armedByDelivery)) shouldBe true
    }

    "keep 60 seconds from the pipeline's last auto-run and 15 from another pipeline's recent start" in {
      val (owner, Vector(first, second)) = seed(2)
      insertRun(first, at(-10))
      await(arm(first, owner, 0))
      fireAt(first) shouldBe at(50)
      await(arm(second, owner, 0))
      fireAt(second) shouldBe at(5) // 15 s after the start at -10
    }

    "not count a manual run, or another owner's pipelines" in {
      val (owner, Vector(pid)) = seed()
      val stranger = seedUser()
      val theirs   = seedPipeline(stranger, seedWebhook(stranger))
      await(arm(theirs, stranger, 0))
      insertRun(pid, at(-1), trigger = "manual")
      await(arm(pid, owner, 0))
      fireAt(pid) shouldBe at(5)
    }
  }

  "a delivery to a pending run" should {
    "leave its due time, whoever set it, and renew the obligation" in {
      val (owner, Vector(pid)) = seed()
      await(arm(pid, owner, 0))
      val before = generation(pid)
      await(arm(pid, owner, 3))
      row(pid).get shouldBe Row(at(5), claimed = false, armedByDelivery = true, notBefore = None)
      generation(pid) should be > before

      await(repo.upsertDebounce(pid, at(900), owner))
      await(arm(pid, owner, 4))
      row(pid).get shouldBe Row(at(900), claimed = false, armedByDelivery = false, notBefore = None)
    }
  }

  "a delivery while a run is claimed" should {
    "be due 60 seconds after the claim when the run has no record yet, still 15 seconds from others" in {
      val (owner, Vector(first, second)) = seed(2)
      await(arm(first, owner, 0))
      val (_, claimedAt) = claim(5)
      claimedAt shouldBe at(5)
      await(arm(second, owner, 6)) // the claimed row still holds its due time of 5
      fireAt(second) shouldBe at(20)
      await(repo.upsertDebounce(second, at(65), owner))
      await(arm(second, owner, 6))
      fireAt(second) shouldBe at(65)
      await(arm(first, owner, 7))
      row(first).get shouldBe Row(at(65), claimed = false, armedByDelivery = true, notBefore = None)
    }

    "keep 15 seconds from a delivery-armed pipeline near the claim plus 60" in {
      val (owner, Vector(first, second)) = seed(2)
      await(arm(first, owner, 0))
      claim(5)
      insertRun(second, at(1))
      await(arm(second, owner, 6))
      fireAt(second) shouldBe at(61)
      await(arm(first, owner, 7))
      fireAt(first) shouldBe at(76)
    }

    "be due by the rules alone when that run is an auto-run in flight" in {
      val (owner, Vector(pid)) = seed()
      await(arm(pid, owner, 0))
      claim(5)
      insertRun(pid, at(6), open = true)
      await(arm(pid, owner, 8))
      fireAt(pid) shouldBe at(66)
    }
  }

  "the armed-row listener" should {
    "be told the row's own due time, and only a future one" in {
      val (owner, Vector(pid)) = seed()
      val told    = new ConcurrentLinkedQueue[Instant]()
      val spoken  = new PipelineAutoRunDebounceRepository(ctx, (_, when) => { told.add(when); () })
      await(arm(pid, owner, 0, spoken))
      await(arm(pid, owner, 2, spoken))
      await(arm(pid, owner, 30, spoken)) // overdue: left to the tick
      told.asScala.toVector shouldBe Vector(at(5), at(5))
    }
  }

  "two sessions arming the same owner's pipelines at once" should {
    "pick times 15 seconds apart" in {
      val (owner, Vector(first, second)) = seed(2)
      val other = plainRepo
      whileHeld(s"SELECT pg_advisory_xact_lock(hashtext('webhook-auto-run:${owner.value}'))", waiters = 2) {
        Future.sequence(Seq(arm(first, owner, 0), arm(second, owner, 0, other)))
      }
      Set(fireAt(first), fireAt(second)) shouldBe Set(at(5), at(20))
    }
  }

  "a claim or a write landing while a delivery arms" should {
    "be read by it: a claim taken meanwhile gives the claimed row's rule" in {
      val (owner, Vector(pid)) = seed()
      await(arm(pid, owner, 0))
      whileHeld(s"UPDATE pipeline_auto_run_debounce SET claimed_at = '${at(5)}' WHERE pipeline_id = '${pid.value}'") {
        arm(pid, owner, 6)
      }
      row(pid).get shouldBe Row(at(65), claimed = false, armedByDelivery = true, notBefore = None)
    }

    "not move a row a dataset write inserted meanwhile" in {
      val (owner, Vector(pid)) = seed()
      whileHeld(s"""INSERT INTO pipeline_auto_run_debounce (pipeline_id, fire_at, triggered_by_user_id)
                    VALUES ('${pid.value}', '${at(3)}', '${owner.value}')""") {
        arm(pid, owner, 0)
      }
      row(pid).get shouldBe Row(at(3), claimed = false, armedByDelivery = false, notBefore = None)
    }
  }

  "a dataset write beside deliveries" should {
    "be due one window after it, although a delivery set a later time" in {
      val (owner, Vector(pid)) = seed()
      insertRun(pid, at(-5))
      await(arm(pid, owner, 0))
      fireAt(pid) shouldBe at(55)
      await(repo.upsertDebounce(pid, at(6), owner))
      row(pid).get shouldBe Row(at(6), claimed = false, armedByDelivery = false, notBefore = None)
    }
  }

  "a guard rejection of a delivery's run" should {
    "keep it spaced from the Retry-After, and keep the Retry-After against a dataset write" in {
      val (owner, Vector(first, second)) = seed(2)
      await(arm(first, owner, 0))
      await(arm(second, owner, 0))
      val (_, firstClaim) = claim(5)
      rearm(first, firstClaim, retryAt = 60, now = 5) shouldBe RearmOutcome.Rearmed(1)
      // The second pipeline holds 20, so the Retry-After of 60 is free.
      row(first).get shouldBe Row(at(60), claimed = false, armedByDelivery = true, notBefore = Some(at(60)))
      val (_, secondClaim) = claim(20)
      rearm(second, secondClaim, retryAt = 60, now = 20) shouldBe RearmOutcome.Rearmed(1)
      row(second).get shouldBe Row(at(75), claimed = false, armedByDelivery = true, notBefore = Some(at(60)))

      await(arm(second, owner, 22))
      row(second).get shouldBe Row(at(75), claimed = false, armedByDelivery = true, notBefore = Some(at(60)))
      await(repo.upsertDebounce(second, at(27), owner))
      row(second).get shouldBe Row(at(60), claimed = false, armedByDelivery = false, notBefore = None)
      await(repo.upsertDebounce(first, at(70), owner))
      fireAt(first) shouldBe at(70)
    }

    "drop it once the allowance is spent, and change nothing for a claim that is gone" in {
      val (owner, Vector(pid)) = seed()
      await(arm(pid, owner, 0))
      val (_, claimedAt) = claim(5)
      rearm(pid, at(1), retryAt = 60, now = 5) shouldBe RearmOutcome.Superseded
      rearm(pid, claimedAt, retryAt = 60, now = 5, max = 0) shouldBe RearmOutcome.Exhausted(0)
      row(pid) shouldBe None
    }

    "set a dataset write's run to the Retry-After exactly, as before" in {
      val (owner, Vector(first, second)) = seed(2)
      await(arm(second, owner, 0))
      await(repo.upsertDebounce(first, at(1), owner))
      val claimed = await(repo.claimDue(at(2), at(-300))).head
      rearm(first, claimed.claimedAt, retryAt = 6, now = 2)
      row(first).get shouldBe Row(at(6), claimed = false, armedByDelivery = false, notBefore = None)
    }
  }

  "a dataset write on a pipeline with a delivery's run pending" should {
    "be woken and submitted after its own window, without a tick" in {
      cleanDb()
      val owner    = seedUser()
      val dataset  = seedDataset(owner)
      val pid      = seedPipeline(owner, seedWebhook(owner))
      addRoot(pid, dataset)
      val instance = newInstance(debounceSeconds = 1L)
      insertRun(pid, Instant.now().minusSeconds(5))
      await(instance.repo.armForDelivery(pid, owner, owner, () => Instant.now()))
      fireAt(pid) should be > Instant.now().plusSeconds(40)
      await(instance.trigger.triggerAutoRun(dataset, AuthenticatedUser(owner), Instant.now()))
      pollUntil(Instant.now().plusSeconds(10))(runCount(pid) == 2) shouldBe true
    }
  }

  private def addRoot(pid: PipelineId, source: DataSourceId): Unit = {
    await(db.run(sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position)
                        VALUES (${UUID.randomUUID().toString}, ${pid.value}, ${source.value}, 1)"""))
    ()
  }
}
