package com.helio.api.account

import com.helio.services.auth.LoginThrottle
import com.helio.testsupport.{AccountDeletionSchema, AccountDeletionSharedWorld}
import org.apache.pekko.http.scaladsl.model.HttpMethods

import java.nio.charset.StandardCharsets

/** HEL-562 D8, D9, D11 (tasks 4.1 and 4.4): two users share in both directions. After the deletion, everything `a` owns
 *  differs only in the named ways, and every run of `a`'s that needs a deleted source (all succeed before) fails and keeps
 *  the saved rows. */
class AccountDeletionOtherUsersSpec extends AccountDeletionSharedWorld {

  "Deleting a user who works inside another user's things" should {

    "change only what is handed over, replaced or bound to the deleted user's own Outputs, and keep saved rows" in {
      stayer = register("keeps")
      goer = register("goes")
      val a = stayer
      val u = goer
      val own       = source(a, "a-source", "v")
      val rooted    = source(u, "u-rooted", "v")
      val rootedTwo = source(u, "u-rooted-two", "v")
      val joined    = source(u, "u-joined", "w")
      val target    = source(u, "u-target", "v")

      // Two roots, lanes of one and of several steps; the editor adds the root on their own source.
      val two = pipeline("two-roots", own)
      share(two, a, u)
      val ownLane  = step(two, a, "limit", limit, root = rootsOf(two).head._1)
      val theirs   = addRoot(two, u, rooted)
      val first    = step(two, u, "limit", limit, root = theirs)
      val second   = step(two, u, "limit", limit, parent = first)
      val aOnTheir = output(two, a, "a-output", second)
      val uOnOwn   = output(two, u, "u-output", ownLane)

      // One root, the deleted user's, with a lane of one step.
      val one = pipeline("one-root", own)
      share(one, a, u)
      val oneTheirs = addRoot(one, u, rootedTwo)
      removeRoot(one, a, rootsOf(one).head._1)
      val _ = output(one, a, "one-output", step(one, u, "limit", limit, root = oneTheirs))

      // Steps that name the deleted user's source.
      val references = Vector("join" -> join(joined), "union" -> union(joined), "lookup" -> lookup(joined)).map {
        case (kind, config) =>
          val id = pipeline(s"uses-$kind", own)
          share(id, a, u)
          val made = step(id, u, kind, config, root = rootsOf(id).head._1)
          val _    = output(id, a, s"$kind-output", made)
          kind -> id
      }

      // An upsert target must be the pipeline OWNER's, so the API refuses the editor's own dataset; such a step can only be
      // older or directly written data. It is added after the first run, which it would itself fail.
      val upserts = pipeline("uses-upsert", own)
      share(upserts, a, u)
      val _ups = output(upserts, a, "upsert-output", step(upserts, a, "limit", limit, root = rootsOf(upserts).head._1))
      val (refusedCode, _) = call(HttpMethods.POST, s"/api/pipelines/$upserts/steps", u,
        s"""{"type":"upsertsource","config":${upsert(target)},"rootId":"${rootsOf(upserts).head._1}"}""")
      refusedCode shouldBe 404

      // The deleted user's image source, whose file `a`'s saved rows come to name.
      seedImageSource()
      val images = pipeline("image", own)
      share(images, a, u)
      val imageRoot = addRoot(images, u, imageSource)
      val _img      = output(images, a, "image-output", step(images, u, "limit", limit, root = imageRoot))

      // Dashboards both ways: what the deleted user made on a's, what a shows of the deleted user's own pipeline.
      seedDashboard(a, dashboard, "a board")
      script(s"INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role) VALUES ('dashboard', '$dashboard', '${u.id}', 'editor')")
      val dataset = source(a, "a-dataset", "v")
      seedPanel("made-by-u", u, "text")
      seedPanel("u-form", u, "form", ", form_config", s""", '{"dataSourceId":"$joined","fields":[]}'""")
      seedPanel("a-form", a, "form", ", form_config", s""", '{"dataSourceId":"$dataset","fields":[]}'""")
      seedPanel("a-image", a, "image", ", image_url", s", '/api/uploads/missing'")
      seedPanel("a-shows-a-output", a, "output", ", output_id", s", '$aOnTheir'")
      await(files.write(formFile, "form".getBytes(StandardCharsets.UTF_8)))
      script(s"""INSERT INTO dataset_rows (id, data_source_id, seq, data, created_at, updated_at, submit_user_id, submit_panel_id)
                 VALUES ('entry', '$dataset', 99, '{"f":{"storageKey":"$formFile"}}', now(), now(), '${u.id}', 'a-form')""")

      val mine = source(u, "u-own-base", "v")
      val uPipeline = pipeline("u-pipeline", mine, u)
      share(uPipeline, u, a, "viewer")
      val uRoot   = rootsOf(uPipeline).head._1
      val uOutput = output(uPipeline, u, "u-own-output", step(uPipeline, u, "limit", limit, root = uRoot))
      seedPanel("a-shows-u-output", a, "output", ", output_id", s", '$uOutput'")
      // What the page says: a panel the deleted user added to the stayer's dashboard goes when it shows their own result.
      seedPanel("u-shows-own", u, "output", ", output_id", s", '$uOutput'")
      script(s"INSERT INTO alert_rules (id, owner_id, metric, condition, name, severity, target_output_id) VALUES ('a-rule', '${a.id}', 'm', '{}', 'a rule', 'info', '$uOutput')")
      // HEL-517: that rule has fired into the stayer's inbox; the entry goes with the rule (ruling 2).
      script(s"""INSERT INTO alert_events (id, alert_rule_id, owner_id, value, severity, state, first_fired_at, last_evaluated_at, target_output_id)
                   VALUES ('a-event', 'a-rule', '${a.id}', '1', 'info', 'firing', now(), now(), '$uOutput');
                 INSERT INTO alert_inbox_entries (alert_event_id, owner_id, delivered_at) VALUES ('a-event', '${a.id}', now())""")

      val all = Vector("two" -> two, "one" -> one, "image" -> images, "upsert" -> upserts) ++ references
      val before1 = all.map { case (name, id) => name -> runPipeline(id) }.toMap
      withClue(before1)(before1.values.toSet shouldBe Set("succeeded"))
      script(s"""INSERT INTO pipeline_steps (id, pipeline_id, parent_step_id, position, op, config)
                 SELECT 'legacy-upsert', pipeline_id, id, 1, 'upsertsource', '${upsert(target)}' FROM pipeline_steps WHERE pipeline_id = '$upserts'""")
      // A saved row that names the file, as an image lane's result does.
      script(s"""INSERT INTO node_snapshots (pipeline_id, root_id, row_index, data) VALUES ('$images', '$imageRoot', 900, '{"content":{"storageKey":"$imageFile"}}')""")
      val saved  = all.map { case (name, id) => name -> savedRows(id) }.toMap
      saved.values.foreach(_ should not be empty)
      // D15: the stayer also holds a row of their own in every table that holds user data.
      script(AccountDeletionSeeds(a.id, register("bystander562").id, "stay562").ownSql)
      script(s"""UPDATE stored_object_deletions SET not_before = now() + interval '30 days' WHERE storage_key = 'images/stay562-gone.png';
                 INSERT INTO login_attempts (email_key, failure_count, window_started_at) VALUES ('${LoginThrottle.emailKey(a.email)}', 1, now())""")
      val before = everythingOfA()
      val userTables = AccountDeletionSchema.userTables(text(AccountDeletionSchema.reachingUsersQuery).toSet)
      (userTables -- before.keySet.map(_.takeWhile(_ != '/'))) shouldBe empty

      requestDeletion(u)
      clock.later(11)
      await(api.accountDeletionJob(clock).runPass()) shouldBe true
      drain()
      clock.later(25 * 60)
      drain()
      val after = everythingOfA()

      // D11, and D3 for the grants TO the deleted user: the only rows of a's that go.
      val gone = before.keySet -- after.keySet
      val goerGrants = before.collect {
        case (k, row) if k.startsWith("resource_permissions/") && (row("grantee_id") == s""""${u.id}"""" || row("resource_id") == s""""$uPipeline"""") => k
      }.toSet
      goerGrants should not be empty
      gone shouldBe Set("panels/a-shows-u-output", "panels/u-shows-own", "alert_rules/a-rule", "alert_events/a-event", "alert_inbox_entries/a-event") ++ goerGrants
      after should contain key "alert_inbox_entries/stay562-event"

      // D9: the only new rows are a's placeholders, one per source of the deleted user that a's pipelines read.
      val placeholders = after.keySet -- before.keySet
      placeholders should have size 3
      placeholders.foreach { key =>
        key should startWith("data_sources/")
        after(key)("name") shouldBe "\"Removed source\""
        after(key)("source_type") shouldBe "\"csv\""
        after(key)("inferred_schema") shouldBe "[]"
      }

      val changed = (before.keySet & after.keySet).toVector.flatMap { key =>
        before(key).keys.filter(column => before(key)(column) != after(key)(column)).map(column => s"$key $column")
      }.toSet
      val goerSources = Set(rooted, rootedTwo, imageSource).map(id => s""""$id"""")
      val uRoots = before.collect {
        case (k, row) if k.startsWith("pipeline_roots/") && goerSources.contains(row("data_source_id")) => s"$k data_source_id"
      }
      uRoots should have size 3
      changed shouldBe uRoots.toSet ++ Set(
        "panels/made-by-u owner_id", "panels/made-by-u created_by", "panels/u-form owner_id", "panels/u-form created_by",
        s"outputs/$uOnOwn owner_id", "dataset_rows/entry submit_user_id"
      )
      after("panels/made-by-u")("owner_id") shouldBe s""""${a.id}""""
      after(s"outputs/$uOnOwn")("owner_id") shouldBe s""""${a.id}""""

      // The files: the image goes although a's saved rows name it; the form entry's file stays with the entry.
      await(files.exists(imageFile)) shouldBe false
      await(files.exists(formFile)) shouldBe true

      val before2 = all.map { case (name, id) => name -> runPipeline(id) }.toMap
      all.foreach { case (name, id) =>
        withClue(s"$name: ${before2(name)} ") {
          before2(name) should startWith("failed")
          savedRows(id) shouldBe saved(name)
        }
      }

      // D15: after the second run, the user id is in no row of a's (run records and their messages included).
      val tables = text("SELECT tablename FROM pg_tables WHERE schemaname = 'public'")
      tables.filter(table => count(s"$table t WHERE strpos(to_jsonb(t)::text, '${u.id}') > 0") > 0).toSet shouldBe Set("audit_events")
      // And the ids, names, values and file keys of what the deleted user owned: only where D16 allows them.
      val theirThings = Vector(rooted, rootedTwo, joined, target, imageSource, mine, uPipeline, uOutput, "u-rooted", "u-joined", "u-target", imageFile)
      val any = theirThings.map(needle => s"strpos(e.value, '$needle') > 0").mkString(" OR ")
      val found = tables.flatMap(table =>
        text(s"SELECT DISTINCT '$table.' || e.key FROM $table t CROSS JOIN LATERAL jsonb_each_text(to_jsonb(t)) e WHERE $any")
      ).toSet
      val allowed = Set(
        "audit_events.resource_id", "audit_events.metadata", "panels.form_config", "pipeline_steps.config", "node_snapshots.data",
        "pipeline_runs.error_log", "pipeline_runs.truncated_reads", "pipelines.last_source_schema", "data_sources.inferred_schema"
      )
      (found -- allowed) shouldBe empty
      found should contain allOf ("pipeline_steps.config", "node_snapshots.data", "pipeline_runs.error_log")
    }
  }
}
