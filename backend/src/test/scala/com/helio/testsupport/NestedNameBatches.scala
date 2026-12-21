package com.helio.testsupport

import spray.json._

/** Small replies whose flattened column names are far longer than the reply itself (HEL-2205): a long parent key repeated in front of every field under it. */
object NestedNameBatches {

  val LongKeyLength: Int = 2000
  val ManyFields: Int    = 17000

  def longKey: String = "k" * LongKeyLength

  private def numbers(n: Int): Vector[(String, JsValue)] = (0 until n).map(i => s"f$i" -> (JsNumber(i): JsValue)).toVector

  /** One object: a 2,000-character key holding 17,000 numeric fields (about 34 million characters of names). */
  def longKeyOverManyFields: JsObject = JsObject(longKey -> JsObject(numbers(ManyFields).toMap))

  /** One object: a 2,000-character key holding 17,000 empty objects (names are built for every one, no leaf is ever emitted). */
  def longKeyOverEmptyObjects: JsObject =
    JsObject(longKey -> JsObject((0 until ManyFields).map(i => s"c$i" -> (JsObject(): JsValue)).toMap))

  /** 1,000 rows, each within any per-row bound: a 200-character key over 40 fields (about 5.6 million counted characters together). */
  def manyRowsSharingALongKey: Vector[JsObject] =
    Vector.fill(1000)(JsObject(("p" * 200) -> JsObject(numbers(40).toMap)))

  /** A flat row of many long keys: nothing nested, so nothing for this limit to refuse. */
  def flatManyLongKeys: JsObject = JsObject((0 until 2000).map(i => (s"w$i" + "z" * 1000) -> (JsNumber(i): JsValue)).toMap)
}
