package com.helio.api.account

import ch.qos.logback.classic.Level
import com.helio.testsupport.{AccountDeletionHarness, RootLogCapture}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.PostgresProfile.api._

import java.nio.charset.StandardCharsets
import scala.concurrent.{Future, Promise}

/** HEL-562 D7/D12: a deletion that stops half-way, or meets data that appeared meanwhile, is finished later. */
class AccountDeletionJobSpec extends AccountDeletionHarness {

  private def requestDeletion(account: Account): Unit = {
    browser(HttpMethods.POST, "/api/account/deletion", account.session, Some(s"""{"password":"${account.password}"}""")) ~> routes ~> check {
      status shouldBe StatusCodes.Accepted
    }
    ()
  }

  private val steps = Vector("providers", "hand-over", "old-settings", "schedules", "dashboards", "pipelines", "sources", "connectors", "rest", "user")

  "An account deletion job" should {

    "not be due before 10 minutes, and be finished by another instance after a stop behind any step" in {
      val user  = register("stops")
      val other = register("stops-other")
      val seeds = AccountDeletionSeeds(user.id, other.id)
      await(superDb.run(SimpleDBIO { c =>
        val s = c.connection.createStatement()
        try s.execute(s"BEGIN; ${seeds.sql} COMMIT;") finally s.close()
      }))
      seeds.ownFiles.foreach(key => await(files.write(key, "x".getBytes(StandardCharsets.UTF_8))))
      requestDeletion(user)
      await(api.accountDeletionJob(clock).runPass()) shouldBe false

      // Each instance restarts from the first step and then stops for good behind one step further on: its pass never
      // completes, exactly like a process that died, so only the end of its lease lets the next one in.
      steps.init.foreach { stopAfter =>
        clock.later(11)
        val stopped = Promise[Unit]()
        val _ = api.accountDeletionJob(clock, step => if (step == stopAfter) { stopped.success(()); Promise[Unit]().future } else Future.unit).runPass()
        await(stopped.future)
        // A second instance does not take over while the lease lasts.
        await(api.accountDeletionJob(clock).runPass()) shouldBe false
      }
      count(s"account_deletions WHERE user_id = '${user.id}' AND attempts = ${steps.size - 1}") shouldBe 1
      clock.later(11)
      await(api.accountDeletionJob(clock).runPass()) shouldBe true
      count(s"users WHERE id = '${user.id}'") shouldBe 0

      // A run that was already going writes a file again; the second pass, a day later, removes it.
      drain()
      await(files.write("images/u562-image.png", "again".getBytes(StandardCharsets.UTF_8)))
      clock.later(25 * 60)
      drain()
      await(files.exists("images/u562-image.png")) shouldBe false
    }

    "retry after data that appeared meanwhile, logging the job and the step and nothing personal" in {
      val user = register("meanwhile")
      requestDeletion(user)
      val dashboard = s"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
                          VALUES ('late-dash', 'late', '${user.id}', now(), now(), '{}', '{}', '${user.id}') RETURNING id"""
      var made = false
      val job = api.accountDeletionJob(clock, step => {
        if (step == "rest" && !made) { made = true; text(dashboard) }
        Future.unit
      })
      val (_, logs) = RootLogCapture.during({
        clock.later(11)
        await(job.runPass()) shouldBe false
        count(s"users WHERE id = '${user.id}'") shouldBe 1
        clock.later(2)
        await(job.runPass()) shouldBe true
      }, Level.INFO)
      val lines = logs.filter(_.contains("ccount deletion"))
      lines.filter(_.contains("failed at step user on attempt 1")).mkString should include("SQLSTATE 23503")
      lines.foreach(line => line should (not include user.id and not include "meanwhile@"))
      count(s"users WHERE id = '${user.id}'") shouldBe 0
    }

    // Last in the file: the three held jobs stay in the table.
    "still run a fourth job when three of its own hang for good" in {
      val hanging = Vector("hang-a", "hang-b", "hang-c").map(register(_))
      val fourth  = register("hang-d")
      (hanging :+ fourth).foreach(requestDeletion)
      val reached = Vector.fill(3)(Promise[Unit]())
      var held    = 0
      val job = api.accountDeletionJob(clock, step =>
        if (held < 3 && step == "providers") { reached(held).success(()); held += 1; Promise[Unit]().future }
        else Future.unit)
      clock.later(11)
      reached.foreach { at =>
        val _ = job.runPass()
        await(at.future)
      }
      // Three hold live leases: the fourth waits.
      await(job.runPass()) shouldBe false
      count(s"users WHERE id = '${fourth.id}'") shouldBe 1

      // Their leases ran out unrenewed. They no longer count, and the job that has waited longest goes before a retry.
      clock.later(11)
      await(job.runPass()) shouldBe true
      count(s"users WHERE id = '${fourth.id}'") shouldBe 0
    }
  }
}
