package com.helio.infrastructure.persistence.sources

import com.helio.domain.model.{StoredJson, StoredShape}
import spray.json._

import scala.collection.immutable.TreeSet

/** HEL-606: the `source_row_state.shape` JSON. */
private[sources] object WebhookShapeCodec {

  def encode(shape: StoredShape): String = {
    def names(set: TreeSet[String]) = JsArray(set.iterator.map(JsString(_)).toVector)
    JsObject("structPaths" -> names(shape.structPaths), "mapPaths" -> names(shape.mapPaths), "untyped" -> names(shape.untyped)).compactPrint
  }

  def decode(raw: String): StoredShape = {
    val fields = StoredJson.parse(raw).asJsObject.fields
    def names(key: String): TreeSet[String] = fields.get(key) match {
      case Some(JsArray(es)) => TreeSet.from(es.iterator.collect { case JsString(s) => s })
      case _                 => TreeSet.empty[String]
    }
    StoredShape(names("structPaths"), names("mapPaths"), names("untyped"))
  }
}
