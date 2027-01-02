package com.helio.api.account

import com.helio.domain.model.{DashboardId, DataSourceId, UserId}
import com.helio.infrastructure.persistence.account.{AccountOwnedRowsRepository, AccountSharedRowsRepository}
import com.helio.testsupport.AccountDeletionSharedWorld
import slick.jdbc.PostgresProfile.api._

/** HEL-562 D7: the job's statements on the deleted user's own rows name the owner themselves. Row level security is only the
 *  second guard: while a grant TO the user exists it admits the grantee, so this calls them with the other user's pipeline
 *  and dashboard still shared. Removing an owner predicate turns this red. */
class AccountDeletionOwnedRowsSpec extends AccountDeletionSharedWorld {

  "The job's statements on the user's own rows" should {

    "list and delete nothing of another user who has shared with them" in {
      stayer = register("shares")
      goer = register("receives")
      val theirSource = source(stayer, "their-source", "v")
      val theirPipeline = pipeline("their-pipeline", theirSource)
      share(theirPipeline, stayer, goer)
      val theirRoot = rootsOf(theirPipeline).head._1
      val _ = output(theirPipeline, stayer, "their-output", step(theirPipeline, stayer, "limit", limit, root = theirRoot))
      runPipeline(theirPipeline) shouldBe "succeeded"
      seedDashboard(stayer, dashboard, "their board")
      script(s"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role) VALUES ('dashboard', '$dashboard', '${goer.id}', 'editor');
                 INSERT INTO pipeline_schedules (id, pipeline_id, kind, expression, timezone) VALUES ('their-schedule', '$theirPipeline', 'interval', '60', 'UTC')""")
      val before = everythingOfA()

      val owned = new AccountOwnedRowsRepository(ctx)
      val user  = UserId(goer.id)
      await(owned.dashboardIds(user)) shouldBe empty
      await(owned.pipelineIds(user)) shouldBe empty
      await(owned.sourceIds(user)) shouldBe empty
      await(owned.connectorIds(user)) shouldBe empty
      await(owned.sourceFileKeys(user, theirSource)) shouldBe empty
      await(owned.deleteSchedules(user))
      await(owned.deleteDashboard(user, DashboardId(dashboard)))
      await(ctx.withUserContext(goer.id)(sql"SELECT count(*) FROM pipelines".as[Int].head)) shouldBe 1

      count("pipeline_schedules WHERE id = 'their-schedule'") shouldBe 1
      everythingOfA() shouldBe before
    }
  }

  "Replacing a deleted user's source" should {

    // Two workers can both read the same (source, owner) pair before either has moved the roots.
    "make one placeholder per owner who still has a root, and never touch an earlier one" in {
      stayer = register("keeper")
      val dropper = register("dropper")
      goer = register("rooter")
      val theirs = source(goer, "shared-by-both", "v")
      val kept   = pipeline("kept", source(stayer, "keeper-own", "v"))
      share(kept, stayer, goer)
      val keptRoot = addRoot(kept, goer, theirs)
      val shown    = output(kept, stayer, "kept-output", step(kept, goer, "limit", limit, root = keptRoot))
      seedDashboard(stayer, "keeper-board", "keeper board")
      script(s"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, owner_id, kind, output_id)
                 VALUES ('keeper-panel', 'keeper-board', 'kept', '${stayer.id}', now(), now(), '{}', '${stayer.id}', 'output', '$shown')""")
      val dropped = pipeline("dropped", source(dropper, "dropper-own", "v"), dropper)
      share(dropped, dropper, goer)
      val droppedRoot = addRoot(dropped, goer, theirs)
      runPipeline(kept) shouldBe "succeeded"
      val saved = savedRows(kept)
      saved should not be empty

      val shared = new AccountSharedRowsRepository(ctx)
      val pairs  = await(shared.foreignRoots(UserId(goer.id)))
      pairs should have size 2
      removeRoot(dropped, dropper, droppedRoot)
      val before = everythingOfA()
      def replaceAll(): Unit = pairs.foreach { case (source, owner) => await(shared.replaceSource(UserId(goer.id), source, owner)) }
      def placeholders(owner: Account) = text(s"SELECT id FROM data_sources WHERE name = 'Removed source' AND owner_id = '${owner.id}'")

      replaceAll()
      val made = placeholders(stayer)
      made should have size 1
      placeholders(dropper) shouldBe empty
      val after = everythingOfA()
      (before.keySet -- after.keySet) shouldBe empty
      (after.keySet -- before.keySet) shouldBe Set(s"data_sources/${made.head}")
      before.keys.filter(key => before(key) != after(key)).toSet shouldBe Set(s"pipeline_roots/$keptRoot")

      // A later attempt with the same pairs, then the whole job.
      replaceAll()
      placeholders(stayer) shouldBe made
      requestDeletion(goer)
      clock.later(11)
      await(api.accountDeletionJob(clock).runPass()) shouldBe true
      placeholders(stayer) shouldBe made
      placeholders(dropper) shouldBe empty
      rootsOf(kept).toMap.apply(keptRoot) shouldBe made.head
      savedRows(kept) shouldBe saved
      count(s"pipeline_steps WHERE pipeline_id = '$kept'") shouldBe 1
      count(s"outputs WHERE pipeline_id = '$kept'") shouldBe 1
      count("panels WHERE id = 'keeper-panel'") shouldBe 1
    }
  }
}
