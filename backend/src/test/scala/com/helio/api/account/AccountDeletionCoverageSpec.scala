package com.helio.api.account

import com.helio.testsupport.{AccountDeletionHarness, AccountDeletionSchema}
import com.helio.services.auth.LoginThrottle
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.PostgresProfile.api._

import java.nio.charset.StandardCharsets

/** HEL-562 D15: a user with a row in every table that holds user data is deleted through the API and the job, and nothing of
 *  theirs is left. A later table with a user reference that the seeds do not cover fails here by name. */
class AccountDeletionCoverageSpec extends AccountDeletionHarness {

  /** D16: the only places that may still hold an id, name or value of the deleted user; all in another user's rows, or audit. */
  private val mayRemain: Set[String] = Set(
    "audit_events.actor_user_id", "audit_events.resource_id", "audit_events.metadata",
    "panels.id", "panels.title",
    "outputs.id", "outputs.name",
    "pipeline_steps.config",
    "dataset_rows.data",
    "node_snapshots.data"
  )

  private def allTables: Set[String] = text(AccountDeletionSchema.allTablesQuery).toSet

  private def reachingUsers: Set[String] = text(AccountDeletionSchema.reachingUsersQuery).toSet

  /** Tables the test neither seeds nor lists as free of user data. */
  private def uncovered(seeded: Set[String]): Set[String] =
    (allTables -- seeded -- AccountDeletionSchema.noUserData.keySet) ++ (AccountDeletionSchema.userTables(reachingUsers) -- seeded)

  /** `table.column` for every cell that contains one of `needles`. */
  private def holding(needles: Seq[String]): Set[String] = {
    val any = needles.map(n => s"strpos(e.value, '$n') > 0").mkString(" OR ")
    allTables.toSeq.flatMap { table =>
      text(s"SELECT DISTINCT '$table.' || e.key FROM $table t CROSS JOIN LATERAL jsonb_each_text(to_jsonb(t)) e WHERE $any")
    }.toSet
  }

  "Deleting an account" should {

    "leave nothing of the user in any table or in the file store, and keep the other user's work" in {
      val u     = register("u562")
      val a     = register("other")
      val seeds = AccountDeletionSeeds(u.id, a.id)
      await(superDb.run(SimpleDBIO { c =>
        val s = c.connection.createStatement()
        try s.execute(s"BEGIN; ${seeds.sql} COMMIT;") finally s.close()
      }))
      val attemptKey = LoginThrottle.emailKey(u.email)
      run(sqlu"INSERT INTO login_attempts (email_key, failure_count, window_started_at) VALUES ($attemptKey, 1, now())")
      (seeds.ownFiles :+ seeds.keptFile).foreach(key => await(files.write(key, "x".getBytes(StandardCharsets.UTF_8))))

      val needles = Seq(u.id, "u562", LoginThrottle.emailKey(u.email), seeds.connector, seeds.credential, seeds.token)
      val seeded  = holding(needles).map(_.takeWhile(_ != '.'))
      uncovered(seeded) shouldBe empty

      browser(HttpMethods.POST, "/api/account/deletion", u.session, Some(s"""{"password":"${u.password}"}""")) ~> routes ~> check {
        status shouldBe StatusCodes.Accepted
      }
      clock.later(11)
      await(api.accountDeletionJob(clock).runPass()) shouldBe true
      drain()
      clock.later(25 * 60)
      drain()

      count(s"users WHERE id = '${u.id}'") shouldBe 0
      (holding(needles) -- mayRemain) shouldBe empty
      // The user id in a row that stays is allowed in the audit log only here (`a` has no undo record).
      holding(Seq(u.id)).map(_.takeWhile(_ != '.')) shouldBe Set("audit_events")

      seeds.ownFiles.filter(key => await(files.exists(key))) shouldBe empty
      await(files.exists(seeds.keptFile)) shouldBe true

      text(s"SELECT owner_id::text || ' ' || created_by FROM panels WHERE id = 'u562-on-a'") shouldBe Vector(s"${a.id} ${a.id}")
      text("SELECT owner_id::text FROM outputs WHERE id = 'a-pl-out'") shouldBe Vector(a.id)
      text("SELECT s.name || ' ' || s.owner_id::text || ' ' || s.source_type FROM pipeline_roots r JOIN data_sources s ON s.id = r.data_source_id WHERE r.pipeline_id = 'a-pl'") shouldBe
        Vector(s"Removed source ${a.id} csv")
      count("pipeline_steps WHERE pipeline_id = 'a-pl'") shouldBe 2
      count("panels WHERE dashboard_id = 'a-dash'") shouldBe 3
      count("node_snapshots WHERE pipeline_id = 'a-pl'") shouldBe 1
      count("dataset_rows WHERE id = 'a-entry' AND submit_user_id IS NULL") shouldBe 1
      text(s"SELECT action || ' ' || metadata::text || ' ' || resource_id FROM audit_events WHERE action LIKE 'account.%' ORDER BY action DESC") shouldBe
        Vector(s"account.deletion.request {} ${u.id}", s"account.deletion.complete {} ${u.id}")
    }

    "name a later table that refers to a user and is not covered" in {
      val before = allTables
      run(sqlu"CREATE TABLE hel562_probe (user_id uuid REFERENCES users (id))")
      try uncovered(before) should contain("hel562_probe")
      finally { run(sqlu"DROP TABLE hel562_probe"); () }
    }
  }
}
