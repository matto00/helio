package com.helio.testsupport

import org.apache.pekko.http.scaladsl.model.{HttpHeader, HttpMethods}
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-609: webhook sources with a row key or the skip setting, driven through the routes. */
abstract class WebhookDedupeFixture extends WebhookIncrementalFixture {

  protected def rowKey(keep: String, columns: String*): JsObject =
    JsObject("columns" -> JsArray(columns.map(JsString(_)).toVector), "keep" -> JsString(keep))

  protected def settingsConfig(key: Option[JsValue], skip: Boolean, mode: Option[String] = Some("incremental")): JsObject =
    JsObject(mode.map(m => "syncMode" -> (JsString(m): JsValue)).toMap ++ key.map("rowKey" -> _) ++
      Option.when(skip)("skipRepeatedDeliveries" -> (JsBoolean(true): JsValue)))

  protected def createWith(config: JsObject, user: String = userA): Reply = {
    val body = JsObject("name" -> JsString("hook"), "type" -> JsString("webhook"), "config" -> config).compactPrint
    send(req(HttpMethods.POST, "/api/sources", user, Some(body)))
  }

  /** A fresh `incremental` source with the settings, and its token. */
  protected def newDeduped(key: Option[JsValue], skip: Boolean = false, user: String = userA): (String, String) = {
    val reply = createWith(settingsConfig(key, skip), user)
    assert(reply.status == 201, s"create answered ${reply.status}: ${reply.body}")
    val id = reply.json.fields("source").asJsObject.fields("id").asInstanceOf[JsString].value
    id -> mint(user, id)
  }

  protected def patchConfig(id: String, fields: (String, JsValue)*): Reply =
    patchSource(id, JsObject("config" -> JsObject(fields: _*)))

  protected def edit(id: String, fields: (String, JsValue)*): Unit = {
    val reply = patchConfig(id, fields: _*)
    assert(reply.status == 200, s"patch answered ${reply.status}: ${reply.body.take(300)}")
  }

  protected def postWith(id: String, token: String, body: String, headers: HttpHeader*): Reply =
    send(delivery(id, Some(token), body, extra = headers))

  protected def idempotency(value: String): HttpHeader = RawHeader("Idempotency-Key", value)

  /** The status' `dedupe` block; empty when it is not sent. */
  protected def dedupe(id: String): Map[String, JsValue] =
    tokenStatus(id).fields.get("dedupe").fold(Map.empty[String, JsValue])(_.asJsObject.fields)

  protected def count(id: String, name: String): Long =
    dedupe(id).getOrElse(name, fail(s"no `$name` in ${dedupe(id)}")).asInstanceOf[JsNumber].value.toLongExact

  /** HEL-2320: `dedupe.keyColumnsWithoutValue`; empty when the field is not sent. */
  protected def withoutValue(id: String): Vector[String] =
    dedupe(id).get("keyColumnsWithoutValue").fold(Vector.empty[String])(_.asInstanceOf[JsArray].elements.map(_.asInstanceOf[JsString].value))

  /** The values of `column` over the stored rows, oldest first, as compact JSON; `-` for a row without it. */
  protected def values(id: String, column: String): Vector[String] = storedRows(id).map(_.fields.get(column).fold("-")(_.compactPrint))

  protected def rememberedIds(id: String): Int =
    await(privilegedDb.run(sql"SELECT count(*) FROM source_delivery_ids WHERE data_source_id = $id".as[Int].head))

  /** Payloads of the source that hold key hashes. */
  protected def hashedPayloads(id: String): Int =
    await(privilegedDb.run(sql"SELECT count(*) FROM webhook_payloads WHERE data_source_id = $id AND row_keys IS NOT NULL".as[Int].head))
}
