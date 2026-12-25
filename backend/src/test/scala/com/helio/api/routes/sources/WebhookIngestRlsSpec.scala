package com.helio.api.routes.sources

import com.helio.domain.model.DataSourceId
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.WebhookIngestFixture
import slick.jdbc.PostgresProfile.api._

/** HEL-604 task 4.4: the webhook tables under FORCE RLS as a role that does not bypass it (`helio_app_test`, the fixture's app pool). */
class WebhookIngestRlsSpec extends WebhookIngestFixture {

  private def asApp[T](user: String)(action: DBIO[T]): T = await(ctx.withUserContext(user)(action))

  "the webhook tables" should {
    "force row-level security and give the privileged role what the hash lookup, engine read and reset need" in {
      for (table <- Vector("webhook_payloads", "webhook_ingest_tokens")) {
        val (rls, forced) = await(superDb.run(sql"SELECT relrowsecurity, relforcerowsecurity FROM pg_class WHERE relname = $table".as[(Boolean, Boolean)].head))
        (rls, forced) shouldBe ((true, true))
        for (privilege <- Vector("SELECT", "INSERT", "UPDATE", "DELETE"))
          await(superDb.run(sql"SELECT has_table_privilege('helio_privileged', $table, $privilege)".as[Boolean].head)) shouldBe true
      }
    }

    "store the owner's delivery and hide both tables from, and refuse writes by, another user" in {
      val (id, token) = newHook()
      post(id, token, """[{"a":1}]""").status shouldBe 200

      asApp(userA)(sql"SELECT count(*) FROM webhook_payloads WHERE data_source_id = $id".as[Int].head) shouldBe 1
      asApp(userA)(sql"SELECT count(*) FROM webhook_ingest_tokens WHERE data_source_id = $id".as[Int].head) shouldBe 1
      asApp(userB)(sql"SELECT count(*) FROM webhook_payloads WHERE data_source_id = $id".as[Int].head) shouldBe 0
      asApp(userB)(sql"SELECT count(*) FROM webhook_ingest_tokens WHERE data_source_id = $id".as[Int].head) shouldBe 0
      asApp(userB)(sqlu"UPDATE webhook_payloads SET rows = '[]' WHERE data_source_id = $id") shouldBe 0
      asApp(userB)(sqlu"DELETE FROM webhook_ingest_tokens WHERE data_source_id = $id") shouldBe 0
      an[Exception] should be thrownBy asApp(userB)(
        sqlu"INSERT INTO webhook_payloads (id, data_source_id, seq, received_at, row_count, byte_count, rows) VALUES (gen_random_uuid(), $id, 99, now(), 0, 2, '[]')"
      )
      storedPayloads(id) should have size 1
    }

    "count and read stored rows on the privileged pool, leaving out a source with no delivery" in {
      val (id, token)  = newHook()
      val (idle, _)    = newHook()
      post(id, token, """[{"a":1},{"a":2}]""").status shouldBe 200
      val repo = new DataSourceRepository(ctx)(system.dispatcher)
      await(repo.webhookRowCounts(Set(id, idle))) shouldBe Map(id -> 2L)
      await(repo.readWebhookRows(DataSourceId(id))) should have size 1
    }

    "leave nothing once the source row is deleted on the privileged pool, as teardown and user deletion delete it" in {
      val (id, token) = newHook()
      post(id, token, """[{"a":1}]""").status shouldBe 200
      await(privilegedDb.run(sqlu"DELETE FROM data_sources WHERE id = $id"))
      storedPayloads(id) shouldBe empty
      await(privilegedDb.run(sql"SELECT count(*) FROM webhook_ingest_tokens WHERE data_source_id = $id".as[Int].head)) shouldBe 0
    }
  }
}
