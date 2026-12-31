package com.helio.infrastructure.persistence.sources

import com.helio.domain.model.{StoredJson, StoredShape}
import spray.json._

import scala.collection.immutable.TreeSet

/** HEL-606: the `source_row_state.shape` JSON. */
private[sources] object WebhookShapeCodec {

  /** HEL-2320: left out while empty, as it is for a source without a row key. */
  val KeyColumnsWithValue: String = "keyColumnsWithValue"

  def encodeNames(set: TreeSet[String]): JsArray = JsArray(set.iterator.map(JsString(_)).toVector)

  def encode(shape: StoredShape): String = {
    val seen = Option.when(shape.keyColumnsWithValue.nonEmpty)(KeyColumnsWithValue -> encodeNames(shape.keyColumnsWithValue))
    JsObject(Map("structPaths" -> encodeNames(shape.structPaths), "mapPaths" -> encodeNames(shape.mapPaths),
      "untyped" -> encodeNames(shape.untyped)) ++ seen).compactPrint
  }

  /** One list of names of the shape; empty for a field that is absent. */
  def decodeNames(raw: Option[String]): TreeSet[String] = namesOf(raw.map(StoredJson.parse(_)))

  private def namesOf(value: Option[JsValue]): TreeSet[String] = value match {
    case Some(JsArray(es)) => TreeSet.from(es.iterator.collect { case JsString(s) => s })
    case _                 => TreeSet.empty[String]
  }

  def decode(raw: String): StoredShape = {
    val fields = StoredJson.parse(raw).asJsObject.fields
    def names(key: String): TreeSet[String] = namesOf(fields.get(key))
    StoredShape(names("structPaths"), names("mapPaths"), names("untyped"), names(KeyColumnsWithValue))
  }
}
