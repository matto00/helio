package com.helio.domain.connectors

import java.util.Locale

/** HEL-542 D6: the account identifier is the only part of the request URL a user chooses, so it is read as dot-separated plain labels and the host
 *  is always that text followed by the constant Snowflake domain. `_` becomes `-` in the host, a form Snowflake documents as equal: Java sends no
 *  TLS server name for a host that holds `_`. The egress guard still runs on the result. */
final case class SnowflakeAccount private (identifier: String) {

  private def labels: Array[String] = identifier.split('.')

  def host: String = identifier.toLowerCase(Locale.ROOT).replace('_', '-') + SnowflakeAccount.DomainSuffix

  /** The account as the token names it: the text as typed, upper case; of a locator (`xy12345.us-east-2.aws`) only its first label. */
  def jwtName: String = labels.head.toUpperCase(Locale.ROOT)
}

object SnowflakeAccount {

  private val DomainSuffix      = ".snowflakecomputing.com"
  private val ChinaDomainSuffix = ".snowflakecomputing.cn"
  private val MaxLength         = 200
  private val MaxLabels         = 4
  private val Label             = "[A-Za-z0-9](?:[A-Za-z0-9_-]{0,61}[A-Za-z0-9])?".r

  val Malformed: String =
    "Invalid account identifier: use the form organization-account (or locator.region.cloud) with letters, digits, '-' and '_' only"
  val UrlGiven: String    = "Enter the account identifier (for example myorg-account123), not a URL"
  val PrivateLink: String = "Private connectivity (privatelink) accounts are not supported"
  val ChinaRegion: String = "Snowflake accounts in China regions are not supported"

  /** A pasted host name, in either of Snowflake's domains, with or without the trailing dot. */
  private def isHostName(raw: String): Boolean = {
    val host = raw.toLowerCase(Locale.ROOT).stripSuffix(".")
    host.endsWith(DomainSuffix) || host.endsWith(ChinaDomainSuffix)
  }

  /** Every `Left` is fixed text: a refused identifier is never quoted. */
  def parse(raw: String): Either[String, SnowflakeAccount] =
    if (raw.contains("://") || raw.contains("/") && raw.toLowerCase(Locale.ROOT).contains("snowflakecomputing") || isHostName(raw)) Left(UrlGiven)
    else {
      val labels = raw.split("\\.", -1)
      if (raw.length > MaxLength || labels.length > MaxLabels || !labels.forall(l => Label.pattern.matcher(l).matches())) Left(Malformed)
      else if (labels.exists(_.equalsIgnoreCase("privatelink"))) Left(PrivateLink)
      else if (labels.drop(1).exists(_.regionMatches(true, 0, "cn-", 0, 3))) Left(ChinaRegion)
      else Right(new SnowflakeAccount(raw))
    }
}
