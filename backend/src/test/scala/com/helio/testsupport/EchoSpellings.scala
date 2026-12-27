package com.helio.testsupport

import java.net.URLEncoder

/** HEL-595: the ways a server may spell a value when it quotes it back in an error body. */
object EchoSpellings {

  private def json(value: String): String = value.flatMap {
    case '"'  => "\\\""
    case '\\' => "\\\\"
    case c    => c.toString
  }

  private def unicode(upper: Boolean)(value: String): String =
    value.map(c => "\\u" + (if (upper) f"${c.toInt}%04X" else f"${c.toInt}%04x")).mkString

  private def percent(value: String): String = value.getBytes("UTF-8").map(b => f"%%${b & 0xff}%02X").mkString

  val all: Vector[(String, String => String)] = Vector(
    "as it is"                      -> ((v: String) => v),
    "JSON"                          -> (json _),
    "JSON with escaped slashes"     -> ((v: String) => json(v).replace("/", "\\/")),
    "HTML-safe JSON"                -> ((v: String) => json(v).flatMap(c => if ("<>&='+".indexOf(c) >= 0) unicode(upper = false)(c.toString) else c.toString)),
    "all \\u escapes, lower hex"    -> (unicode(upper = false) _),
    "all \\u escapes, upper hex"    -> (unicode(upper = true) _),
    "URL encoded"                   -> ((v: String) => URLEncoder.encode(v, "UTF-8")),
    "URL encoded, lower hex"        -> ((v: String) => "%[0-9A-F]{2}".r.replaceAllIn(URLEncoder.encode(v, "UTF-8"), _.matched.toLowerCase)),
    "URL encoded with %20 spaces"   -> ((v: String) => URLEncoder.encode(v, "UTF-8").replace("+", "%20")),
    "every byte percent encoded"    -> (percent _),
    // As JavaScript's `encodeURI` leaves it: the plus sign bare, everything else encoded.
    "URL encoded keeping the plus"  -> ((v: String) => URLEncoder.encode(v, "UTF-8").replace("+", "%20").replace("%2B", "+"))
  )
}
