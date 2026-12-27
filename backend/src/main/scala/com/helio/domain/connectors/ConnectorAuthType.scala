package com.helio.domain.connectors

/** The auth vocabulary a brand draws from (HEL-2181). Declaring a value changes no create path and no stored shape:
 *  `ConnectorAuthShape` still reads `none`, `bearer` and `api_key` from a stored REST connector, and `basic` today
 *  means a SQL source's own user and password. `OAuth2` is implemented for the `google_sheets` provider only (HEL-504);
 *  the generic flow is HEL-595.
 *
 *  `implemented` has no default value on purpose: a default getter lives on the companion, which would be read while
 *  the companion is still initialising its own case objects. */
sealed abstract class ConnectorAuthType(val wire: String, val implemented: Boolean)

object ConnectorAuthType {
  /** Named `NoAuth`, not `None`: a member called `None` shadows `scala.None` for every file that imports it. */
  case object NoAuth extends ConnectorAuthType("none", true)
  case object Bearer extends ConnectorAuthType("bearer", true)
  case object ApiKey extends ConnectorAuthType("api_key", true)
  case object Basic  extends ConnectorAuthType("basic", true)
  /** Implemented for the `google_sheets` provider ONLY (HEL-504): a `rest_api` Connector with `config.oauthProvider: "google_sheets"` takes its
   *  bearer token from the owner's Google Sheets grant (HEL-492). Any other provider is refused at create and at read; generic OAuth2 is HEL-595. */
  case object OAuth2 extends ConnectorAuthType("oauth2", true)
  /** HEL-527: a Google service-account JSON key, stored encrypted as a `connector_credentials` row; only the `bigquery` kind uses it. */
  case object ServiceAccount extends ConnectorAuthType("service_account", true)

  /** HEL-568: an access key id and secret, stored encrypted as one `connector_credentials` row; only the `s3` kind uses it. */
  case object AccessKey extends ConnectorAuthType("access_key", true)

  /** HEL-542: an RSA private key, stored encrypted as one `connector_credentials` row; only the `snowflake` kind uses it. */
  case object KeyPair extends ConnectorAuthType("key_pair", true)

  val all: Vector[ConnectorAuthType] = Vector(NoAuth, Bearer, ApiKey, Basic, OAuth2, ServiceAccount, AccessKey, KeyPair)
}
