package com.helio.api.http

import com.helio.domain.json.CuratedDecode
import spray.json.{DeserializationException, JsonParser}

/** HEL-1924: the one place a request-body decode failure becomes client-facing text.
 *
 *  A parser or spray message quotes the request input (a truncated body quotes the whole offending line, a wrong type
 *  quotes the value), so a body carrying a secret would be echoed back in the `400`. This turns any decode failure
 *  into a fixed sentence, keeping a declared field path and any message raised through
 *  `CuratedDecode.curatedDecodeError`, which carries no input by construction. */
object BodyDecodeErrors {

  val NotJson: String      = "The request body is not valid JSON."
  val MissingField: String = "A required field is missing."
  val WrongShape: String   = "The request body does not match the expected shape."

  def clientMessage(t: Throwable): String = t match {
    case _: JsonParser.ParsingException => NotJson
    case d: DeserializationException =>
      val suffix = if (d.fieldNames.isEmpty) "" else s" (field: ${d.fieldNames.mkString(".")})"
      if (CuratedDecode.isCurated(d)) d.getMessage + suffix
      else if (d.getCause.isInstanceOf[NoSuchElementException]) MissingField + suffix
      else WrongShape + suffix
    case _ => WrongShape
  }
}
