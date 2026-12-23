package com.helio.domain.engine

import spray.json._

import scala.collection.immutable.{SortedMap, TreeMap}
import scala.collection.mutable
import scala.util.Try

/** HEL-2221: the same-hash limit (HEL-2212's [[SourceReadLimits.MaxSameHashNames]]) for the names a CALLER chooses in a request body, where HEL-2212 bounded the names
 *  Helio reads from a source. Names that share one `String.hashCode` make every Scala hashed map of them quadratic, and nine of them never occur by chance.
 *
 *  Use [[problem]] (or [[jsonProblem]] for a config's JSON) on the write path of any new name-keyed request field, BEFORE a hashed collection of the names is built,
 *  and [[stringMap]] where a decoder builds a `Map[String, String]` that a stored read also reaches (a stored read must never refuse). Never call it from a stored read
 *  (HEL-2221 C1). The message quotes no name. */
object RequestNameLimits {

  /** The one refusal text; it does NOT start with `SourceReadLimits.HeaderSameHashPrefix`, so the read-limit classifier never maps it to a read-limit status. */
  val Message: String =
    s"Too many names in this request share one hash code (more than ${SourceReadLimits.MaxSameHashNames} of them); rename some of them"

  /** The refusal when more than 8 different `names` share one hash code. Linear; never builds a hashed collection of the names. */
  def problem(names: Iterable[String]): Option[String] =
    if (SourceReadLimits.tooManySameHash(names)) Some(Message) else None

  /** The refusal for a config's JSON: ONE union of every object key and every string value anywhere in it. Iterative, so a deeply nested body cannot overflow the stack. */
  def jsonProblem(json: JsValue): Option[String] = {
    val names = mutable.ArrayBuffer.empty[String]
    val todo  = mutable.Stack[JsValue](json)
    while (todo.nonEmpty) todo.pop() match {
      case JsObject(fields) => fields.foreach { case (k, v) => names += k; todo.push(v) }
      case JsArray(items)   => items.foreach(todo.push)
      case JsString(s)      => names += s
      case _                => ()
    }
    problem(names)
  }

  /** [[jsonProblem]] of a raw JSON text; an unparseable text is not this check's concern (the config's own decoder reports it). */
  def rawProblem(raw: String): Option[String] =
    Try(JsonParser(raw)).toOption.flatMap(jsonProblem)

  /** A JSON object of strings as a `Map[String, String]`, the way spray's `mapFormat` builds it, unless more than 8 keys share one hash code: then a `TreeMap` (a
   *  logarithm per operation whatever the hash codes). The branch keeps ordinary maps exactly as they were, so a fold over a rename config keeps its order, and a
   *  stored read never refuses. */
  def readStringMap(json: JsValue): Map[String, String] = json match {
    case JsObject(fields) =>
      def str(v: JsValue): String = v match {
        case JsString(s) => s
        case other       => deserializationError("Expected String as JsString, but got " + other)
      }
      if (SourceReadLimits.tooManySameHash(fields.keys)) TreeMap.from(fields.iterator.map { case (k, v) => k -> str(v) })
      else fields.map { case (k, v) => k -> str(v) }
    case other => deserializationError("Expected Map as JsObject, but got " + other)
  }

  /** The `Map[String, String]` format for maps whose keys a caller chooses: [[readStringMap]] and [[writeStringMap]]. Declare it as an implicit in a case class's
   *  companion, or mix in `NameKeyedMapFormat`, so `jsonFormatN` finds it and not spray's generic `mapFormat`. */
  val stringMapFormat: RootJsonFormat[Map[String, String]] = new RootJsonFormat[Map[String, String]] {
    def read(json: JsValue): Map[String, String] = readStringMap(json)
    def write(m: Map[String, String]): JsValue   = writeStringMap(m)
  }

  /** JSON of a string map without rebuilding a hashed map of a sorted one. */
  def writeStringMap(m: Map[String, String]): JsObject = m match {
    // A `TreeMap`, not a `VectorMap` (whose key index is a hashed map: quadratic on same-hash keys).
    case sorted: SortedMap[String, String] => JsObject(TreeMap.from(sorted.iterator.map { case (k, v) => k -> (JsString(v): JsValue) }))
    case other                             => JsObject(other.map { case (k, v) => k -> (JsString(v): JsValue) })
  }
}
