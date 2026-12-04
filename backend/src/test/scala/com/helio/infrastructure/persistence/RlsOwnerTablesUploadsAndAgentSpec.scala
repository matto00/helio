package com.helio.infrastructure.persistence

import com.helio.infrastructure.persistence.agents.{AgentMemoryRepository, AgentPreferencesRepository}
import com.helio.infrastructure.persistence.sources.ImageUploadRepository
import com.helio.domain.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** Part of the split of `RlsOwnerTablesSpec`: see RlsOwnerTablesSpec for the shared setup and rationale. */
class RlsOwnerTablesUploadsAndAgentSpec extends AnyWordSpec with Matchers with RlsOwnerTablesSupport {



  /** Seed via `ImageUploadRepository.insert` (not raw SQL like the helpers
   *  above) — this is the real write path, so the assertions below prove
   *  the repository's `withUserContext` call actually goes through the
   *  owner RLS policy rather than merely asserting the policy exists. */
  private def seedImageUpload(ownerId: UserId): String = {
    val upload = ImageUpload(
      id         = ImageUploadId(UUID.randomUUID().toString),
      ownerId    = ownerId,
      storageKey = s"images/${UUID.randomUUID().toString}.png",
      mimeType   = "image/png",
      filename   = "photo.png",
      sizeBytes  = 123L,
      createdAt  = Instant.now()
    )
    await(imageUploadRepo.insert(upload))
    upload.id.value
  }

  "RLS on image_uploads" should {

    "ImageUploadRepository.insert runs in the uploading user's context — ownerA sees only their own upload" in {
      cleanDb()
      val idA = seedImageUpload(ownerA)
      val idB = seedImageUpload(ownerB)

      val rows = await(ctx.withUserContext(ownerA.value)(
        sql"SELECT id FROM image_uploads".as[String]
      ))

      rows.toSet shouldBe Set(idA)
      rows should not contain idB
    }

    "withUserContext(ownerB) cannot see ownerA's uploads" in {
      cleanDb()
      val idA = seedImageUpload(ownerA)
      seedImageUpload(ownerB)

      val rows = await(ctx.withUserContext(ownerB.value)(
        sql"SELECT id FROM image_uploads".as[String]
      ))

      rows should not contain idA
    }

    "withSystemContext (privileged pool) sees all uploads regardless of owner" in {
      cleanDb()
      val idA = seedImageUpload(ownerA)
      val idB = seedImageUpload(ownerB)

      val rows = await(ctx.withSystemContext(
        sql"SELECT id FROM image_uploads".as[String]
      ))

      rows.toSet should contain allOf (idA, idB)
    }
  }


  /** Seed via `AgentPreferencesRepository.put` (not raw SQL like the `seedSource`/`seedDataType`
   *  helpers above) — this is the real write path, so the assertions below prove the
   *  repository's `withUserContext` call actually goes through the V81 owner RLS policy rather
   *  than merely asserting the policy exists (mirrors `seedImageUpload` above). */
  private def seedAgentPreferences(ownerId: UserId, note: String): AgentPreferences = {
    val prefs = AgentPreferences(
      userId              = ownerId,
      defaultSeriesColors = Some(Vector("#123456")),
      defaultPanelStyle   = Some(JsObject("background" -> JsString("dark"))),
      namingConventions   = None,
      extras              = JsObject("note" -> JsString(note)),
      memoryEnabled       = true
    )
    await(agentPreferencesRepo.put(ownerId, prefs))
  }

  "RLS on agent_preferences" should {

    "AgentPreferencesRepository.put runs in the caller's own context — ownerA sees only their own row" in {
      cleanDb()
      seedAgentPreferences(ownerA, "a")
      seedAgentPreferences(ownerB, "b")

      val rows = await(ctx.withUserContext(ownerA.value)(
        sql"SELECT user_id::text FROM agent_preferences".as[String]
      ))

      rows.toSet shouldBe Set(ownerA.value)
      rows should not contain ownerB.value
    }

    "withUserContext(ownerB) cannot see ownerA's row" in {
      cleanDb()
      seedAgentPreferences(ownerA, "a")
      seedAgentPreferences(ownerB, "b")

      val rows = await(ctx.withUserContext(ownerB.value)(
        sql"SELECT user_id::text FROM agent_preferences".as[String]
      ))

      rows should not contain ownerA.value
    }

    "ownerA's context cannot overwrite ownerB's row via AgentPreferencesRepository.put" in {
      cleanDb()
      seedAgentPreferences(ownerB, "original")

      // ownerA attempts to upsert a row keyed to ownerB's user_id, but put() always runs under
      // withUserContext(the userId argument) — so this exercises the RLS policy from ownerB's
      // own write context, which is the only context AgentPreferencesRepository.put ever uses
      // (design.md Decision 3: never withSystemContext). A genuine cross-user overwrite attempt
      // (ownerA's SESSION writing a row claiming ownerB's user_id) is rejected by the USING
      // clause's implicit WITH CHECK when attempted directly against the app pool.
      val attempted = intercept[Exception] {
        Await.result(
          appDb.run(DBIO.seq(
            sql"SELECT set_config('app.current_user_id', ${ownerA.value}, true)".as[String],
            sqlu"""INSERT INTO agent_preferences (user_id, preferences, updated_at)
                   VALUES (${ownerB.value}::uuid, '{"extras":{"note":"hijacked"}}'::jsonb, now())
                   ON CONFLICT (user_id) DO UPDATE SET preferences = EXCLUDED.preferences"""
          ).transactionally),
          10.seconds
        )
      }
      attempted should not be null

      val stillOwnerBs = await(ctx.withSystemContext(
        sql"SELECT preferences::text FROM agent_preferences WHERE user_id = ${ownerB.value}::uuid".as[String].head
      ))
      stillOwnerBs should include("original")
    }

    "withSystemContext (privileged pool) sees all rows regardless of owner" in {
      cleanDb()
      seedAgentPreferences(ownerA, "a")
      seedAgentPreferences(ownerB, "b")

      val rows = await(ctx.withSystemContext(
        sql"SELECT user_id::text FROM agent_preferences".as[String]
      ))

      rows.toSet should contain allOf (ownerA.value, ownerB.value)
    }
  }


  /** Seed via `AgentMemoryRepository.add` (not raw SQL like the `seedSource`/`seedDataType`
   *  helpers above) — this is the real write path, so the assertions below prove the
   *  repository's `withUserContext` call actually goes through the V82 owner RLS policy rather
   *  than merely asserting the policy exists (mirrors `seedImageUpload`/`seedAgentPreferences`
   *  above). */
  private def seedAgentMemory(ownerId: UserId, content: String): AgentMemoryEntry = {
    val entry = AgentMemoryEntry(
      id         = AgentMemoryId(UUID.randomUUID().toString),
      ownerId    = ownerId,
      kind       = AgentMemoryKind.Fact,
      content    = content,
      createdAt  = Instant.now(),
      lastUsedAt = None
    )
    await(agentMemoryRepo.add(entry, cap = 100, retentionDays = 36500))
  }

  "RLS on agent_memory" should {

    "AgentMemoryRepository.add runs in the caller's own context — ownerA sees only their own entries" in {
      cleanDb()
      val entryA = seedAgentMemory(ownerA, "a")
      val entryB = seedAgentMemory(ownerB, "b")

      val rows = await(ctx.withUserContext(ownerA.value)(
        sql"SELECT id::text FROM agent_memory".as[String]
      ))

      rows.toSet shouldBe Set(entryA.id.value)
      rows should not contain entryB.id.value
    }

    "withUserContext(ownerB) cannot see ownerA's entries" in {
      cleanDb()
      val entryA = seedAgentMemory(ownerA, "a")
      seedAgentMemory(ownerB, "b")

      val rows = await(ctx.withUserContext(ownerB.value)(
        sql"SELECT id::text FROM agent_memory".as[String]
      ))

      rows should not contain entryA.id.value
    }

    "ownerA's context cannot delete ownerB's entry via AgentMemoryRepository.delete" in {
      cleanDb()
      val entryB = seedAgentMemory(ownerB, "b")

      val deleted = await(agentMemoryRepo.delete(entryB.id, AuthenticatedUser(ownerA)))
      deleted shouldBe false

      val stillThere = await(ctx.withSystemContext(
        sql"SELECT id::text FROM agent_memory WHERE id = ${entryB.id.value}::uuid".as[String]
      ))
      stillThere shouldBe Seq(entryB.id.value)
    }

    "ownerA's context cannot clear ownerB's entries via AgentMemoryRepository.clear" in {
      cleanDb()
      seedAgentMemory(ownerA, "a")
      seedAgentMemory(ownerB, "b")

      val clearedByA = await(agentMemoryRepo.clear(AuthenticatedUser(ownerA)))
      clearedByA shouldBe 1

      val ownerBCount = await(ctx.withSystemContext(
        sql"SELECT COUNT(*) FROM agent_memory WHERE owner_id = ${ownerB.value}::uuid".as[Int].head
      ))
      ownerBCount shouldBe 1
    }

    "withSystemContext (privileged pool) sees all entries regardless of owner" in {
      cleanDb()
      val entryA = seedAgentMemory(ownerA, "a")
      val entryB = seedAgentMemory(ownerB, "b")

      val rows = await(ctx.withSystemContext(
        sql"SELECT id::text FROM agent_memory".as[String]
      ))

      rows.toSet should contain allOf (entryA.id.value, entryB.id.value)
    }
  }

  // ── fail-closed: missing session var raises error on app pool ─────────────

  "RLS fail-closed property" should {

    /** When `app.current_user_id` has never been SET in the session,
     *  `current_setting('app.current_user_id')::uuid` in the USING clause
     *  raises `ERROR: unrecognized configuration parameter`.  The fail-closed
     *  contract is that no rows are visible without an explicit user context. */
    "SELECT on data_sources without app.current_user_id set raises an error" in {
      cleanDb()
      seedSource(ownerA)

      // Run directly on the app pool — no SET LOCAL, no helio_app_test setup.
      // The RLS USING clause evaluates current_setting without missing_ok,
      // which raises ERROR when the GUC has never been set.
      val future = appDb.run(sql"SELECT id FROM data_sources".as[String])
      val thrown = intercept[Exception] {
        Await.result(future, 5.seconds)
      }
      // PostgreSQL error text varies across versions; we confirm it is an exception.
      thrown should not be null
    }
  }
}
