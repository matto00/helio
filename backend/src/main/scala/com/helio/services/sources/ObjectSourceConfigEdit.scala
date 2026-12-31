package com.helio.services.sources

import com.helio.services.ServiceError
import spray.json._

/** HEL-2316: the config edit of a `gcs` or `s3` source. Only what is read inside the stored bucket can change: the bucket, the region and the
 *  endpoint decide where the stored key is sent, and an edit has no way to take a new key. */
object ObjectSourceConfigEdit {

  private[sources] val Editable: Set[String] =Set("rowCap", "objectKey", "objectMatch", "refreshMode", "format")

  val Keys: ConfigMergePatch.EditKeys = ConfigMergePatch.EditKeys(
    editable    = Editable,
    fixed       = Set("bucket", "region", "endpoint", "serviceAccountKey", "accessKeyId", "secretAccessKey", "clientEmail", "hasServiceAccountKey", "hasAccessKey"),
    notNullable = Set("objectKey"),
    fixedAdvice = "; create a new source"
  )

  /** The config to store and the editable keys whose STORED value changes: both sides are rendered from a domain config, so a patch that only
   *  restates a value (`refreshMode: "same"`, a format with spaces round it) changes nothing.
   *
   *  @param keys     the kind's keys ([[Keys]] for `gcs` and `s3`; HEL-2321: a `bigquery` or `snowflake` edit passes its own)
   *  @param validate the rules create applies, minus the key
   *  @param keepKey  takes the credential link (and the key's identity) from the stored config, never from a payload */
  def apply[P, C](patch: JsObject, keys: ConfigMergePatch.EditKeys, stored: C, render: C => P, validate: P => Either[String, C], keepKey: C => C)(
      implicit fmt: RootJsonFormat[P]): Either[ServiceError, (C, Vector[String])] =
    ConfigMergePatch(patch, keys, render(stored)).flatMap { case (merged, _) =>
      validate(merged).left.map(ServiceError.BadRequest(_)).map { valid =>
        val next   = keepKey(valid)
        val before = render(stored).toJson.asJsObject.fields
        val after  = render(next).toJson.asJsObject.fields
        next -> keys.editable.filter(k => before.get(k) != after.get(k)).toVector.sorted
      }
    }
}
