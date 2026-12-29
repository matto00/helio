package com.helio.services.sources

import com.helio.services.ServiceError
import spray.json._

import scala.util.{Failure, Success, Try}

/** The config merge-patch of a source edit: which keys a kind lets the owner change, and the overlay of the patch on the STORED payload. */
object ConfigMergePatch {

  /** One kind's keys. A `fixed` key exists on the source but cannot change after create; `null` on a `notNullable` key is refused.
   *  `fixedAdvice` ends the refusal of a fixed key with what the user can do instead. */
  final case class EditKeys(editable: Set[String], fixed: Set[String], notNullable: Set[String], fixedAdvice: String = "")

  /** Key allowlist, overlay, decode (a type error names the offending key, never a 500). Returns the merged payload and the names of the
   *  patched keys whose value differs from the stored one. */
  def apply[P](patch: JsObject, keys: EditKeys, stored: P)(implicit fmt: RootJsonFormat[P]): Either[ServiceError, (P, Vector[String])] = {
    val storedJson = stored.toJson.asJsObject
    keyError(patch, keys).map(m => Left(ServiceError.BadRequest(m))).getOrElse {
      val merged = overlay(storedJson, patch)
      Try(merged.convertTo[P]) match {
        case Success(payload) => Right(payload -> patch.fields.keys.toVector.sorted.filter(k => merged.fields.get(k) != storedJson.fields.get(k)))
        case Failure(_: DeserializationException) =>
          val bad = patch.fields.keys.toVector.sorted.find(k => Try(overlay(storedJson, JsObject(k -> patch.fields(k))).convertTo[P]).isFailure)
          Left(ServiceError.BadRequest(bad.fold("the stored config could not be read")(k => s"$k has an invalid value or type")))
        case Failure(other) => throw other
      }
    }
  }

  /** `null` removes an optional key; anything else replaces it. */
  private def overlay(stored: JsObject, patch: JsObject): JsObject =
    JsObject(patch.fields.foldLeft(stored.fields) {
      case (acc, (k, JsNull)) => acc - k
      case (acc, (k, v))      => acc.updated(k, v)
    })

  /** The first problem with the patch's key set, as a client-safe sentence (key names are matched against fixed sets before they are echoed). */
  private def keyError(patch: JsObject, edit: EditKeys): Option[String] =
    if (patch.fields.isEmpty) Some("config must name at least one field")
    else {
      val keys = patch.fields.keys.toVector.sorted
      keys.find(edit.fixed).map(k => s"$k cannot be changed after the source is created${edit.fixedAdvice}")
        .orElse(keys.find(!edit.editable(_)).map(k => s"unknown config field $k"))
        .orElse(keys.find(k => edit.notNullable(k) && patch.fields(k) == JsNull).map(k => s"$k must not be null"))
    }
}
