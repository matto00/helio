package com.helio.domain.connectors

/** The auth vocabulary a brand draws from (HEL-2181). Declaring a value changes no create path and no stored shape:
 *  `ConnectorAuthShape` still reads `none`, `bearer` and `api_key` from a stored REST connector, and `basic` today
 *  means a SQL source's own user and password. For a Connector, `OAuth2` is implemented for the `google_sheets` provider only (HEL-504).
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
  /** For a Connector, implemented for the `google_sheets` provider ONLY (HEL-504): a `rest_api` Connector with `config.oauthProvider: "google_sheets"`
   *  takes its bearer token from the owner's Google Sheets grant (HEL-492). Any other provider is refused at create and at read. The `twitch`
   *  kind (HEL-2257) is `oauth2` too, with its own grant and no Connector. */
  case object OAuth2 extends ConnectorAuthType("oauth2", true)
  /** HEL-527: a Google service-account JSON key, stored encrypted as a `connector_credentials` row; only the `bigquery` kind uses it. */
  case object ServiceAccount extends ConnectorAuthType("service_account", true)

  /** HEL-568: an access key id and secret, stored encrypted as one `connector_credentials` row; only the `s3` kind uses it. */
  case object AccessKey extends ConnectorAuthType("access_key", true)

  /** HEL-595: the server signs in as itself at a token URL; the client secret is the Connector's stored credential. A type of its own, not
   *  [[OAuth2]] with a grant field, because `oauth2` means "no stored secret" wherever it is checked. */
  case object OAuth2ClientCredentials extends ConnectorAuthType("oauth2_client_credentials", true)

  /** HEL-2275: a person signs in at the provider and grants access; the Connector's stored credential is the client secret. A type of its own
   *  for the reason [[OAuth2ClientCredentials]] is. */
  case object OAuth2AuthorizationCode extends ConnectorAuthType("oauth2_authorization_code", true)

  /** HEL-542: an RSA private key, stored encrypted as one `connector_credentials` row; only the `snowflake` kind uses it. */
  case object KeyPair extends ConnectorAuthType("key_pair", true)

  val all: Vector[ConnectorAuthType] = Vector(NoAuth, Bearer, ApiKey, Basic, OAuth2, ServiceAccount, AccessKey, OAuth2ClientCredentials, KeyPair, OAuth2AuthorizationCode)
}
