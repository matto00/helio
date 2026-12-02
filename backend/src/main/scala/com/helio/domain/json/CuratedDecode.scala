package com.helio.domain.json

import spray.json._

import scala.annotation.tailrec

/** HEL-1924: the opt-in marker for request-body decode messages that are safe to show a client.
 *
 *  A decode failure's text is shown to the client only when it was raised through [[curatedDecodeError]], whose
 *  argument is static text, a declared constant, or the JSON KIND of the offending value ([[jsonKindName]]), never the
 *  value itself. Every other `DeserializationException`, `ParsingException` or stray runtime exception is replaced by a
 *  fixed sentence in `BodyDecodeErrors.clientMessage`, so a new message is safe by default.
 *
 *  Curatedness rides on the exception's `cause` chain, not on a subclass: spray's `ProductFormats` re-throws a nested
 *  member's error as a NEW plain `DeserializationException` that keeps `msg` and `cause`, so a subclass would be lost
 *  at every nesting level while the cause survives. `CuratedDecodeGuardSpec` keeps this file the only place that builds
 *  the marker. */
object CuratedDecode {

  /** Stackless cause that marks a `DeserializationException` as curated. */
  private object CuratedDecodeMarker extends RuntimeException("curated decode error", null, false, false)

  /** Fails the decode with `msg`, which a client may see: it must carry no request input. */
  def curatedDecodeError(msg: String): Nothing =
    throw DeserializationException(msg, CuratedDecodeMarker)

  /** True when `t` or anything in its cause chain was raised by [[curatedDecodeError]]. */
  def isCurated(t: Throwable): Boolean = {
    @tailrec
    def loop(c: Throwable, hops: Int): Boolean =
      if (c == null || hops > 16) false
      else if (c eq CuratedDecodeMarker) true
      else loop(c.getCause, hops + 1)
    loop(t, 0)
  }

  /** The JSON kind of `v` as a phrase ("a string", "an object"), never its content. */
  def jsonKindName(v: JsValue): String = v match {
    case _: JsArray   => "an array"
    case _: JsString  => "a string"
    case _: JsNumber  => "a number"
    case _: JsObject  => "an object"
    case JsBoolean(_) => "a boolean"
    case JsNull       => "null"
    case _            => "an unexpected shape"
  }
}
