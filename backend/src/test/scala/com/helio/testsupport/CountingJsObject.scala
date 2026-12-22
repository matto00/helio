package com.helio.testsupport

import spray.json._

import java.util.concurrent.atomic.AtomicLong
import scala.collection.immutable.VectorMap

/** HEL-2212: a `JsObject` whose field map counts every look-up (`get`, and so `contains`/`apply`) and every field it hands out by iteration (`iterator`, and so
 *  `keySet`, `keys` and `foreach`), into one shared counter. A pass over a batch is then measured in fields touched, not in time. */
final class FieldCounter {
  private val n = new AtomicLong(0L)
  def add(k: Long): Unit = { n.addAndGet(k); () }
  def count: Long        = n.get()
}

private final class CountingFields(inner: Map[String, JsValue], counter: FieldCounter) extends Map[String, JsValue] {
  override def get(key: String): Option[JsValue] = { counter.add(1L); inner.get(key) }
  override def iterator: Iterator[(String, JsValue)] = inner.iterator.map { kv => counter.add(1L); kv }
  override def removed(key: String): Map[String, JsValue]                 = new CountingFields(inner.removed(key), counter)
  override def updated[V1 >: JsValue](key: String, value: V1): Map[String, V1] = inner.updated(key, value)
  override def size: Int                                                  = inner.size
}

object CountingJsObject {

  /** `fields` as a `JsObject` that counts into `counter`. */
  def apply(counter: FieldCounter, fields: (String, JsValue)*): JsObject = JsObject(new CountingFields(VectorMap(fields: _*), counter))

  /** The same object, its nested objects included, counting into `counter`. */
  def counting(counter: FieldCounter, o: JsObject): JsObject =
    JsObject(new CountingFields(VectorMap(o.fields.toSeq.map {
      case (k, v: JsObject) => k -> (counting(counter, v): JsValue)
      case other            => other
    }: _*), counter))
}
