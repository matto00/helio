package com.helio.domain.connectors

import spray.json._

import scala.util.Try

/** HEL-568 D6: the user's own S3 access key id and secret, validated, and nothing else. It is the ONLY credential an `s3` read ever signs with: it
 *  is built from the encrypted credential stored for the source (`S3AccessKey.parse`) or from the create request (`validated`), never from the
 *  environment, a credentials file or a metadata endpoint.
 *
 *  `toString` is redacted: a key must not reach a log line or an error through string interpolation. */
final class S3AccessKey private (val id: String, private[connectors] val secret: String) {
  override def toString: String = "S3AccessKey(<redacted>)"

  /** The stored form: one JSON object, written into one encrypted connector credential. */
  def toJson: String = JsObject("accessKeyId" -> JsString(id), "secretAccessKey" -> JsString(secret)).compactPrint
}

object S3AccessKey {

  /** The one message of every refusal of a key: it names what is wrong in general terms and quotes none of the input. */
  val Malformed: String = "The S3 access key is not valid: the access key id and the secret access key must be plain printable text"

  private def printable(s: String): Boolean = s.forall(c => c > 0x20 && c < 0x7f)

  /** The id is 3 to 128 printable ASCII characters with no whitespace, `/`, `,` or `=` (they would break the `Credential=` scope); the secret is 1
   *  to 256 printable non-space ASCII characters. AWS, R2 and MinIO keys all fit. */
  def validated(id: String, secret: String): Either[String, S3AccessKey] = {
    val idOk     = id.length >= 3 && id.length <= 128 && printable(id) && !id.exists(c => c == '/' || c == ',' || c == '=')
    val secretOk = secret.nonEmpty && secret.length <= 256 && printable(secret)
    if (idOk && secretOk) Right(new S3AccessKey(id, secret)) else Left(Malformed)
  }

  /** Parses the stored JSON. Any blob that is not exactly an object of two valid strings is [[Malformed]]. */
  def parse(raw: String): Either[String, S3AccessKey] =
    Try(raw.parseJson).toOption.collect { case o: JsObject => o }.toRight(Malformed).flatMap { obj =>
      def text(name: String): Option[String] = obj.fields.get(name).collect { case JsString(s) => s }
      (text("accessKeyId"), text("secretAccessKey")) match {
        case (Some(id), Some(secret)) => validated(id, secret)
        case _                        => Left(Malformed)
      }
    }
}
