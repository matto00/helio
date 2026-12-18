package com.helio.domain.connectors

import org.apache.pekko.http.scaladsl.model.ContentType
import spray.json._

/** HEL-1717 design.md D1/D2: the one validator for `config.defaultHeaders`, called by `ConnectorEntityService.create` and `update`
 *  before anything is written. A refusal names the header and never echoes its value, so a token pasted into a value never lands in
 *  a response or a log line.
 *
 *  Rules: an object of string to string; a name is an RFC 9110 token of 1 to 64 characters; a value has no CR, LF or NUL and is at
 *  most 2048 characters (outer spaces are trimmed before storing: HTTP strips them anyway); at most 20 headers; no two names equal
 *  ignoring case; a `Content-Type` value parses as a media type; no reserved name. */
object ConnectorHeaders {

  val MaxHeaders: Int     = 20
  val MaxNameLength: Int  = 64
  val MaxValueLength: Int = 2048

  /** Credential-carrying and message-framing names (lower case). `apiKeyName` of a header-placed `api_key` connector is reserved too. */
  private val Reserved: Set[String] = Set(
    "authorization", "proxy-authorization", "cookie", "host", "content-length", "transfer-encoding", "connection",
    "upgrade", "te", "keep-alive", "proxy-connection", "trailer", "expect"
  )

  private val TokenChars = "!#$%&'*+-.^_`|~"

  private def isTokenChar(c: Char): Boolean =
    (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || TokenChars.indexOf(c) >= 0

  /** Validates `config.defaultHeaders` and returns the config with values trimmed, or a `400` message naming the header. A config
   *  without the key is returned unchanged. */
  def validate(config: JsObject): Either[String, JsObject] =
    config.fields.get("defaultHeaders") match {
      case None                    => Right(config)
      case Some(JsObject(entries)) =>
        checkEntries(config, entries).map(trimmed => JsObject(config.fields + ("defaultHeaders" -> JsObject(trimmed))))
      case Some(_) => Left("defaultHeaders must be an object of header names to string values")
    }

  private def checkEntries(config: JsObject, entries: Map[String, JsValue]): Either[String, Map[String, JsValue]] = {
    val apiKeyHeader = reservedApiKeyName(config)
    if (entries.size > MaxHeaders) Left(s"At most $MaxHeaders headers are allowed")
    else
      entries.toVector.foldLeft[Either[String, Vector[(String, JsValue)]]](Right(Vector.empty)) {
        case (acc, (name, raw)) => acc.flatMap(done => checkOne(name, raw, apiKeyHeader).map(v => done :+ (name -> v)))
      }.flatMap { checked =>
        checkDuplicates(checked.map(_._1)).map(_ => checked.toMap)
      }
  }

  private def reservedApiKeyName(config: JsObject): Option[String] = {
    def str(k: String): Option[String] = config.fields.get(k).collect { case JsString(s) => s }
    if (str("authType").contains("api_key") && str("apiKeyPlacement").contains("header")) str("apiKeyName").map(_.toLowerCase) else None
  }

  private def checkOne(name: String, raw: JsValue, apiKeyHeader: Option[String]): Either[String, JsValue] =
    if (name.isEmpty) Left("A header name must not be empty")
    else if (name.length > MaxNameLength) Left(s"Header name '$name' is longer than $MaxNameLength characters")
    else if (!name.forall(isTokenChar)) Left(s"Header name '$name' is not a valid HTTP header name")
    else
      reservedReason(name, apiKeyHeader) match {
        case Some(reason) => Left(reason)
        case None         =>
          raw match {
            case JsString(value) => checkValue(name, value).map(JsString(_))
            case _               => Left(s"Header '$name' must have a string value")
          }
      }

  private def reservedReason(name: String, apiKeyHeader: Option[String]): Option[String] = {
    val lower = name.toLowerCase
    if (lower == "authorization")
      Some(s"Header '$name' is reserved and cannot be set here; to send a credential in Authorization use an api_key connector with key name Authorization, which keeps it encrypted")
    else if (Reserved.contains(lower)) Some(s"Header '$name' is reserved and cannot be set here")
    else if (apiKeyHeader.contains(lower)) Some(s"Header '$name' is this connector's own api key header and cannot be set here")
    else None
  }

  private def checkValue(name: String, value: String): Either[String, String] =
    if (value.exists(c => c == '\r' || c == '\n' || c == '\u0000')) Left(s"Header '$name' has a value with a line break or NUL character")
    else {
      val trimmed = value.trim
      if (trimmed.length > MaxValueLength) Left(s"Header '$name' has a value longer than $MaxValueLength characters")
      else if (name.equalsIgnoreCase("content-type") && ContentType.parse(trimmed).isLeft)
        Left(s"Header '$name' must be a media type such as application/json")
      else Right(trimmed)
    }

  private def checkDuplicates(names: Vector[String]): Either[String, Unit] =
    names
      .foldLeft[Either[String, Map[String, String]]](Right(Map.empty)) {
        case (Left(e), _)    => Left(e)
        case (Right(seen), n) =>
          seen.get(n.toLowerCase) match {
            case Some(first) => Left(s"Header names must be unique ignoring case ('$n' repeats '$first')")
            case None        => Right(seen + (n.toLowerCase -> n))
          }
      }
      .map(_ => ())
}
