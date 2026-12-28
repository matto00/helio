package com.helio.api.routes.sources

import com.helio.domain.model.{AuthenticatedUser, DataSourceId, UserId, WebhookSource}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.WebhookIncrementalFixture
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant

/** HEL-606 tasks 1.8 and 1.12: switching the mode changes no rows, prices what is stored, and nothing else can edit the config. */
class WebhookIncrementalSwitchSpec extends WebhookIncrementalFixture {

  private def facts(id: String) = (storedPayloads(id), storedSchema(id))

  "a switch to incremental" should {
    "keep the stored rows, and later deliveries add to them" in {
      val (id, token) = newHook()
      accept(id, token, numbered(1, 3))
      val before = facts(id)
      val reply  = switchMode(id, "incremental")
      withClue(reply.body)(reply.status shouldBe 200)
      reply.json.fields("source").asJsObject.fields("config") shouldBe JsObject("syncMode" -> JsString("incremental"))
      facts(id) shouldBe before
      accept(id, token, numbered(4, 2))
      rowCountOf(runResult(pipelineOver(id))) shouldBe 5
    }

    "keep the widest row stored in replace mode readable when map-like objects arrive at the same path" in {
      val (id, token) = newHook()
      val wide        = "q" * 1999900
      accept(id, token, s"""[{"P":{"long":"$wide"}}]""")
      switchMode(id, "incremental").status shouldBe 200
      accept(id, token, (1 to 5).map(i => s"""{"P":{"k$i":$i}}""").mkString("[", ",", "]"))
      previewRows(id) should have size 6
      rowCountOf(runResult(pipelineOver(id))) shouldBe 6
    }

    "answer 422 and stay in replace mode when the stored column names are too long to add to" in {
      val (id, token) = newHook()
      accept(id, token, (1 to 600).map(i => s""""k$i${"x" * 1100}":1""").mkString("{", ",", "}"))
      val reply = switchMode(id, "incremental")
      reply.status shouldBe 422
      reply.body should include("create a new source")
      storedConfig(id) shouldBe JsObject.empty
      accept(id, token, """{"a":1}""")
    }

    "write a name sent with it" in {
      val (id, _) = newHook()
      patchSource(id, JsObject("name" -> JsString("renamed"), "config" -> JsObject("syncMode" -> JsString("incremental")))).status shouldBe 200
      val row = await(privilegedDb.run(sql"SELECT name, config::text FROM data_sources WHERE id = $id".as[(String, String)].head))
      row._1 shouldBe "renamed"
      row._2 should include("incremental")
    }
  }

  "a switch to replace" should {
    "keep the rows until the next delivery, which removes them all" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 2))
      accept(id, token, numbered(3, 2))
      val before = facts(id)
      switchMode(id, "replace").status shouldBe 200
      storedConfig(id) shouldBe JsObject.empty
      facts(id) shouldBe before
      previewRows(id) should have size 4
      rowCountOf(runResult(pipelineOver(id))) shouldBe 4
      accept(id, token, numbered(9, 1))
      storedRows(id).map(_.fields("n")) shouldBe Vector(JsNumber(9))
      storedPayloads(id) should have size 1
    }
  }

  "the config of a webhook source" should {
    "accept only syncMode, with a value it knows" in {
      val (id, _) = newHook()
      switchMode(id, "append").status shouldBe 400
      patchSource(id, JsObject("config" -> JsObject("rootSelector" -> JsString("a")))).status shouldBe 400
      patchSource(id, JsObject("config" -> JsObject("syncMode" -> JsString("incremental"), "rootSelector" -> JsString("a")))).status shouldBe 400
      storedConfig(id) shouldBe JsObject.empty
    }

    "not be switched by another user" in {
      val (id, _) = newHook()
      switchMode(id, "incremental", userB).status shouldBe 404
      storedConfig(id) shouldBe JsObject.empty
    }

    "not be switched while webhookSource is off for the owner" in {
      val (id, _) = newHook(user = userB)
      await(privilegedDb.run(sqlu"UPDATE users SET tier = 'free' WHERE id = $userB::uuid"))
      try {
        val reply = switchMode(id, "incremental", userB)
        reply.status shouldBe 403
        reply.body should include("FEATURE_OFF")
      } finally await(privilegedDb.run(sqlu"UPDATE users SET tier = 'owner' WHERE id = $userB::uuid"))
      storedConfig(id) shouldBe JsObject.empty
    }

    "survive a rename that read the source before the switch" in {
      val (id, _) = newHook()
      val repo    = new DataSourceRepository(ctx)(system.dispatcher)
      val user    = AuthenticatedUser(UserId(userA))
      val before  = await(repo.findByIdOwned(DataSourceId(id), user)).get
      switchMode(id, "incremental").status shouldBe 200
      await(repo.rename(before.id, "late rename", Instant.now(), user))
      storedConfig(id) shouldBe JsObject("syncMode" -> JsString("incremental"))
      await(repo.findByIdOwned(DataSourceId(id), user)).get.name shouldBe "late rename"
    }

    "survive a whole-row update built from a read before the switch" in {
      val (id, _) = newHook()
      val repo    = new DataSourceRepository(ctx)(system.dispatcher)
      val user    = AuthenticatedUser(UserId(userA))
      val before  = await(repo.findByIdOwned(DataSourceId(id), user)).get.asInstanceOf[WebhookSource]
      switchMode(id, "incremental").status shouldBe 200
      await(repo.update(before.copy(name = "late update"), user))
      storedConfig(id) shouldBe JsObject("syncMode" -> JsString("incremental"))
      await(repo.findByIdOwned(DataSourceId(id), user)).get.name shouldBe "late update"
    }
  }
}
