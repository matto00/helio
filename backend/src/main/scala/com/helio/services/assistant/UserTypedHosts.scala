package com.helio.services.assistant

import com.helio.infrastructure.ai.ClaudeToolMessage

import scala.util.Try

/** HEL-1862 design D5: the hosts the user typed in their OWN messages of this conversation. Only `Text` blocks of
 *  user-role turns count, plus the message being sent. A `ToolResult` block (it lives in a user-role turn in the
 *  Messages API shape), an assistant turn and a `ServerToolResult` (web search) never do. Extraction works on the raw
 *  text, never through a URI parser that rejects non-ASCII hosts. Over-extraction (a file name read as a host) is
 *  harmless: it only approves a name the user typed. */
object UserTypedHosts {

  private val UrlPattern =
    """(?i)(jdbc:postgresql|jdbc:mysql|postgresql|postgres|mysql|https?)://([^\s<>"']+)""".r
  private val TokenSplit    = """[\s,;()<>"'`]+""".r
  private val BareHost      = """^((?:[\p{L}\p{N}\-]+\.)+\p{L}{2,}|\d{1,3}(?:\.\d{1,3}){3}|\[[0-9A-Fa-f:]+\])(?::(\d{1,5}))?$""".r
  private val BarePorts     = Seq(80, 443, 5432, 3306)
  private val TrailingPunct = """[.:!?]+$""".r

  def from(history: Seq[ClaudeToolMessage], message: String): Set[HostKey] = fromTexts(UserOwnText.texts(history, message))

  /** HEL-2007: extraction from already-selected user texts (refinement keeps its own turns, not a tool-message history). */
  def fromTexts(texts: Seq[String]): Set[HostKey] = texts.flatMap(keysOf).toSet

  private def keysOf(text: String): Seq[HostKey] = {
    val fromUrls = UrlPattern.findAllMatchIn(text).flatMap(m => urlKeys(m.group(1).toLowerCase, m.group(2))).toSeq
    val rest     = UrlPattern.replaceAllIn(text, " ")
    val bare     = TokenSplit.split(rest).toSeq.filter(_.nonEmpty).flatMap(bareKeys)
    fromUrls ++ bare
  }

  private def urlKeys(scheme: String, rest: String): Seq[HostKey] = {
    val authority = rest.takeWhile(c => c != '/' && c != '?' && c != '#')
    val hostPort  = authority.substring(authority.lastIndexOf('@') + 1)
    splitHostPort(hostPort).toSeq.flatMap { case (host, port) =>
      HostKey.canonical(host).toSeq.flatMap { h =>
        val ports = port.map(Seq(_)).getOrElse(Seq(defaultPort(scheme)))
        ports.map(HostKey(h, _))
      }
    }
  }

  private def bareKeys(token: String): Seq[HostKey] = {
    val cleaned = TrailingPunct.replaceFirstIn(token, "")
    cleaned match {
      case BareHost(host, port) =>
        val parsedPort = Option(port).flatMap(p => Try(p.toInt).toOption).filter(validPort)
        if (port != null && parsedPort.isEmpty) Seq.empty
        else HostKey.canonical(host).toSeq.flatMap(h => parsedPort.map(Seq(_)).getOrElse(BarePorts).map(HostKey(h, _)))
      case _ => Seq.empty
    }
  }

  private def splitHostPort(hostPort: String): Option[(String, Option[Int])] =
    if (hostPort.startsWith("[")) {
      val close = hostPort.indexOf(']')
      if (close < 0) None
      else portOf(hostPort.substring(close + 1)).map(p => (hostPort.substring(0, close + 1), p))
    } else {
      val colon = hostPort.lastIndexOf(':')
      if (colon < 0) Some((hostPort, None))
      else portOf(hostPort.substring(colon)).map(p => (hostPort.substring(0, colon), p))
    }

  /** `Some(None)` for no port, `Some(Some(p))` for `:p`, `None` for a malformed suffix. */
  private def portOf(suffix: String): Option[Option[Int]] =
    if (suffix.isEmpty) Some(None)
    else if (suffix.startsWith(":")) Try(suffix.drop(1).toInt).toOption.filter(validPort).map(p => Some(p))
    else None

  private def validPort(p: Int): Boolean = p >= 1 && p <= 65535

  private def defaultPort(scheme: String): Int = scheme match {
    case "http"                                  => 80
    case "https"                                 => 443
    case "postgres" | "postgresql" | "jdbc:postgresql" => 5432
    case _                                       => 3306
  }
}
