package com.helio.api.http

import org.apache.pekko.http.scaladsl.model.Uri

/** HEL-1861: renders a request for a log line without any query VALUE. A query string can carry a capability (a share
 *  token, an OAuth `code`/`state`), so a log line keeps the method, the path and the parameter NAMES only; every value
 *  becomes [[Mask]]. Masking every value (not a denylist of known names) fails closed when a new capability parameter
 *  appears.
 *
 *  Never throws: it runs inside the top-level exception handler, and a throw there would fall through to Pekko's default
 *  handler outside `cors`. Any query that does not split into plain `name=value` pairs (a bare `&`, a value-less pair,
 *  a malformed escape) is rendered as one mask, `?<redacted>`. */
object LogSafeUri {

  val Mask: String = "<redacted>"

  def render(method: String, uri: Uri): String =
    try s"$method ${uri.path}${queryPart(uri.rawQueryString)}"
    catch { case _: Throwable => s"$method <unrenderable uri>" }

  private def queryPart(raw: Option[String]): String = raw match {
    case None | Some("") => ""
    case Some(q) =>
      val pairs = q.split("&", -1).toSeq
      val names = pairs.map { p =>
        val i = p.indexOf('=')
        if (i <= 0) None else Some(p.substring(0, i)).filter(isPlainName)
      }
      if (names.forall(_.isDefined)) names.flatten.map(n => s"$n=$Mask").mkString("?", "&", "")
      else s"?$Mask"
  }

  private def isPlainName(n: String): Boolean = n.forall(c => c.isLetterOrDigit || c == '_' || c == '-' || c == '.' || c == '[' || c == ']')
}
