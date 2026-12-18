package com.helio.domain.connectors

/** The auth vocabulary a brand draws from (HEL-2181). Declaring a value changes no create path and no stored shape:
 *  `ConnectorAuthShape` still reads `none`, `bearer` and `api_key` from a stored REST connector, and `basic` today
 *  means a SQL source's own user and password. `OAuth2` is the reserved slot for HEL-595 and HEL-492; nothing
 *  accepts it yet, so `implemented` is false.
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
  case object OAuth2 extends ConnectorAuthType("oauth2", false)
  /** HEL-527: a Google service-account JSON key, stored encrypted as a `connector_credentials` row; only the `bigquery` kind uses it. */
  case object ServiceAccount extends ConnectorAuthType("service_account", true)

  val all: Vector[ConnectorAuthType] = Vector(NoAuth, Bearer, ApiKey, Basic, OAuth2, ServiceAccount)
}
