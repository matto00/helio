package com.helio.api.routes.sources

import com.helio.domain.model.{AuthenticatedUser, DataSourceId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.{Reply, WebhookDedupeFixture}
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.{blocking, ExecutionContext, Future}

/** HEL-609 D1, D7: creating a source with the settings, and setting, changing and removing them on one that holds rows. */
class WebhookRowKeyEditSpec extends WebhookDedupeFixture {

  private def key(keep: String = "last", columns: Seq[String] = Seq("id")): (String, JsValue) = "rowKey" -> rowKey(keep, columns: _*)
  private val skipOn: (String, JsValue)                                                       = "skipRepeatedDeliveries" -> JsTrue

  private def configOf(reply: Reply): JsObject = reply.json.fields("source").asJsObject.fields("config").asJsObject

  /** Runs between the two reads of the token status: the source first, then what it holds. */
  @volatile private var betweenStatusReads: () => Unit = () => ()

  override protected def dataSourceRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): DataSourceRepository =
    new DataSourceRepository(ctx)(ec) {
      override def webhookTokenStatus(user: AuthenticatedUser, id: DataSourceId) =
        Future(blocking(betweenStatusReads())).flatMap(_ => super.webhookTokenStatus(user, id))
    }

  private def storedShape(id: String): JsObject =
    await(privilegedDb.run(sql"SELECT shape::text FROM source_row_state WHERE data_source_id = $id".as[String].head)).parseJson.asJsObject

  "creating a source with the settings" should {
    "store and answer them, and leave the setting out when off" in {
      val on = createWith(JsObject("syncMode" -> JsString("incremental"), key("first"), skipOn))
      on.status shouldBe 201
      configOf(on).fields("rowKey") shouldBe rowKey("first", "id")
      configOf(on).fields("skipRepeatedDeliveries") shouldBe JsTrue
      val off = createWith(JsObject("syncMode" -> JsString("incremental"), "skipRepeatedDeliveries" -> JsFalse))
      off.status shouldBe 201
      configOf(off).fields.keySet should not contain "skipRepeatedDeliveries"
    }

    "refuse a bad setting, and either setting without incremental, with 400" in {
      val bad = Vector(
        JsObject("syncMode" -> JsString("incremental"), "rowKey" -> JsString("id")),
        JsObject("syncMode" -> JsString("incremental"), "rowKey" -> JsObject("columns" -> JsArray(JsString("id")))),
        JsObject("syncMode" -> JsString("incremental"), "skipRepeatedDeliveries" -> JsString("yes")),
        JsObject(key()), JsObject("syncMode" -> JsString("replace"), key()), JsObject(skipOn)
      )
      bad.foreach(config => withClue(config.compactPrint)(createWith(config).status shouldBe 400))
    }
  }

  "setting a key on a source with rows" should {
    "change no row, then replace every stored row of a key that arrives" in {
      val (id, token) = newIncremental()
      accept(id, token, """[{"id":17,"s":1},{"id":18,"s":2},{"id":17,"s":3}]""")
      val before = storedPayloads(id)
      edit(id, key())
      storedPayloads(id) shouldBe before
      storedConfig(id).fields("rowKey") shouldBe rowKey("last", "id")
      storedConfig(id).fields("syncMode") shouldBe JsString("incremental")
      count(id, "rowsWithoutKey") shouldBe 0
      accept(id, token, """{"id":17,"s":4}""")
      values(id, "s") shouldBe Vector("2", "4")
      count(id, "replacedRows") shouldBe 2
    }

    "say at once how many rows have no value in a mistyped column, and start the counts again" in {
      val (id, token) = newDeduped(Some(rowKey("first", "id")))
      accept(id, token, """[{"id":1},{"id":1},{"id":2}]""")
      count(id, "leftOutRows") shouldBe 1
      edit(id, key("first", Seq("idd")))
      count(id, "leftOutRows") shouldBe 0
      count(id, "rowsWithoutKey") shouldBe 2
    }

    "keep the hashes and the counts when only the row to keep changes, and drop them when the key is removed" in {
      val (id, token) = newDeduped(Some(rowKey("first", "id")))
      accept(id, token, """[{"id":1,"s":1},{"id":1,"s":2}]""")
      edit(id, key("last"))
      count(id, "leftOutRows") shouldBe 1
      accept(id, token, """{"id":1,"s":3}""")
      values(id, "s") shouldBe Vector("3")
      edit(id, "rowKey" -> JsNull)
      storedConfig(id).fields.keySet should not contain "rowKey"
      hashedPayloads(id) shouldBe 0
      accept(id, token, """{"id":1,"s":4}""")
      values(id, "s") shouldBe Vector("3", "4")
    }
  }

  "a switch of mode" should {
    "to replace remove both settings, the hashes and the remembered ids, and refuse a setting beside it" in {
      val (id, token) = newDeduped(Some(rowKey("last", "id")), skip = true)
      postWith(id, token, """{"id":1}""", idempotency("a")).status shouldBe 200
      rememberedIds(id) shouldBe 1
      patchConfig(id, "syncMode" -> JsString("replace"), key()).status shouldBe 400
      patchConfig(id, "syncMode" -> JsString("replace"), "rowKey" -> JsNull).status shouldBe 400
      edit(id, "syncMode" -> JsString("replace"))
      storedConfig(id).fields.keySet shouldBe Set.empty
      hashedPayloads(id) shouldBe 0
      rememberedIds(id) shouldBe 0
      patchConfig(id, key()).status shouldBe 400
      patchConfig(id, skipOn).status shouldBe 400
    }

    "to incremental with a key in one request hash the stored rows under the shape it decides" in {
      val id = createSource(userA)
      val token = mint(userA, id)
      // Six rows of five keys each, none shared: below the map threshold, so `m` is one column.
      val rows = (1 to 6).map(i => s"""{"id":$i,"m":{"k$i":1,"j$i":2,"l$i":3,"h$i":4,"g$i":5}}""")
      accept(id, token, rows.mkString("[", ",", "]"))
      columns(id).keySet should contain("m")
      edit(id, "syncMode" -> JsString("incremental"), key("first", Seq("m")))
      accept(id, token, rows(1))
      storedRows(id).size shouldBe 6
      count(id, "leftOutRows") shouldBe 1
      count(id, "rowsWithoutKey") shouldBe 0
    }

    "back to incremental with no delivery in between use the stored shape" in {
      val (id, token) = newIncremental()
      accept(id, token, """[{"id":1}]""")
      accept(id, token, """[{"id":2}]""")
      edit(id, "syncMode" -> JsString("replace"))
      edit(id, "syncMode" -> JsString("incremental"), key("first"))
      accept(id, token, """[{"id":1},{"id":2},{"id":3}]""")
      values(id, "id") shouldBe Vector("1", "2", "3")
    }
  }

  "a key column that no stored row has" should {
    "be named at once, and keep the next delivery from replacing" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"shop":"A","order":17,"s":1}""")
      edit(id, key("last", Seq("shpo", "order")))
      withoutValue(id) shouldBe Vector("shpo")
      accept(id, token, """{"shop":"B","order":17,"s":2}""")
      values(id, "s") shouldBe Vector("1", "2")
    }

    "not be named for columns the stored rows have, which replace at once" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"shop":"A","order":17,"s":1}""")
      edit(id, key("last", Seq("shop", "order")))
      withoutValue(id) shouldBe empty
      accept(id, token, """{"shop":"A","order":17,"s":2}""")
      values(id, "s") shouldBe Vector("2")
    }

    "be found over the stored rows by a switch to incremental that sets the key" in {
      val id    = createSource(userA)
      val token = mint(userA, id)
      accept(id, token, """[{"shop":"A","order":17,"s":1}]""")
      edit(id, "syncMode" -> JsString("incremental"), key("last", Seq("shop", "order", "region")))
      withoutValue(id) shouldBe Vector("region")
      edit(id, key("last", Seq("shop", "order")))
      accept(id, token, """{"shop":"A","order":17,"s":2}""")
      values(id, "s") shouldBe Vector("2")
    }

    "stay named when only the row to keep changes, start again with other columns, and go with the key" in {
      val (id, token) = newDeduped(Some(rowKey("last", "shpo", "order")))
      accept(id, token, """{"shop":"A","order":17}""")
      for (keep <- Seq("first", "last")) {
        edit(id, key(keep, Seq("shpo", "order")))
        withoutValue(id) shouldBe Vector("shpo")
      }
      edit(id, key("last", Seq("shop", "order")))
      withoutValue(id) shouldBe empty
      edit(id, key("last", Seq("order", "shpo")))
      withoutValue(id) shouldBe Vector("shpo")
      storedShape(id).fields.keySet should contain("keyColumnsWithValue")
      edit(id, "rowKey" -> JsNull)
      storedShape(id).fields.keySet should not contain "keyColumnsWithValue"
      withoutValue(id) shouldBe empty
    }

    "be listed for the key the answer is read with, when the key changes while the status is read" in {
      val (id, token) = newDeduped(Some(rowKey("last", "shpo", "order")))
      accept(id, token, """{"shop":"A","order":17}""")
      for ((columns, expected) <- Seq(Seq("shop", "order") -> Vector.empty[String], Seq("shpo", "order") -> Vector("shpo"))) {
        betweenStatusReads = () => { betweenStatusReads = () => (); edit(id, key("last", columns)) }
        try withClue(columns.toString)(withoutValue(id) shouldBe expected)
        finally betweenStatusReads = () => ()
      }
    }
  }

  "a change of settings" should {
    "be refused for a bad value or another key, writing nothing" in {
      val (id, _) = newIncremental()
      val before  = storedConfig(id)
      Vector[(String, JsValue)](
        "rowKey" -> JsString("id"), "rowKey" -> rowKey("newest", "id"), "rowKey" -> rowKey("last"), "skipRepeatedDeliveries" -> JsNull,
        "skipRepeatedDeliveries" -> JsString("true")
      ).foreach(field => withClue(field.toString)(patchConfig(id, field).status shouldBe 400))
      patchConfig(id, key(), "rootSelector" -> JsString("a")).status shouldBe 400
      storedConfig(id) shouldBe before
    }

    "be refused with FEATURE_OFF while the flag is off for the owner" in {
      val (id, _) = newDeduped(None, user = userB)
      await(privilegedDb.run(sqlu"UPDATE users SET tier = 'free' WHERE id = $userB::uuid"))
      try {
        val reply = patchSource(id, JsObject("config" -> JsObject(key())), userB)
        reply.status shouldBe 403
        reply.body should include("FEATURE_OFF")
      } finally await(privilegedDb.run(sqlu"UPDATE users SET tier = 'owner' WHERE id = $userB::uuid"))
    }

    "keep both of two changes made at once" in {
      val (id, token) = newIncremental()
      accept(id, token, """[{"id":1}]""")
      holding { c =>
        sqlOn(c, s"SELECT 1 FROM data_sources WHERE id = '$id' FOR UPDATE")
        val first  = sendF(req(HttpMethods.PATCH, s"/api/data-sources/$id", userA,
          Some(JsObject("config" -> JsObject(key())).compactPrint)))
        val second = sendF(req(HttpMethods.PATCH, s"/api/data-sources/$id", userA,
          Some(JsObject("config" -> JsObject(skipOn)).compactPrint)))
        eventually(lockWaiters() >= 2)
        c.commit()
        await(first).status shouldBe 200
        await(second).status shouldBe 200
      }
      storedConfig(id).fields.keySet shouldBe Set("syncMode", "rowKey", "skipRepeatedDeliveries")
      hashedPayloads(id) shouldBe 1
    }
  }
}
