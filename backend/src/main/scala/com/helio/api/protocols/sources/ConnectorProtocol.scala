package com.helio.api.protocols.sources

import com.helio.domain.connectors.{BrandIcon, ConnectorBrand, ConnectorMetadata}
import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import spray.json._


/** Wire shape for one `ConnectorFieldDescriptor` — a name/label/secret-flag
 *  descriptor only, never a value. */
final case class ConnectorFieldDescriptorResponse(name: String, label: String, secret: Boolean)

/** Wire shape for one `ConnectorMetadata` entry, as returned by
 *  `GET /api/connector-types` and the `list_connector_types` MCP tool. */
final case class ConnectorMetadataResponse(
    kind: String,
    displayName: String,
    supportsIncremental: Boolean,
    authKind: String,
    transport: String,
    billedPerRead: Boolean,
    requiredFields: Vector[ConnectorFieldDescriptorResponse]
)

object ConnectorMetadataResponse {
  def fromDomain(metadata: ConnectorMetadata): ConnectorMetadataResponse =
    ConnectorMetadataResponse(
      kind                = metadata.kind,
      displayName         = metadata.displayName,
      supportsIncremental = metadata.supportsIncremental,
      authKind            = metadata.authKind,
      transport           = metadata.transport.wire,
      billedPerRead       = metadata.billedPerRead,
      requiredFields      = metadata.requiredFields.map(f =>
        ConnectorFieldDescriptorResponse(name = f.name, label = f.label, secret = f.secret)
      )
    )
}

/** `icon.type` is `generic` (key = an icon key) or `logo` (key = an asset key). */
final case class BrandIconResponse(`type`: String, key: String)

/** Wire shape for one `ConnectorBrand`, as returned by `GET /api/connector-brands` (HEL-2181). The logo-usage record
 *  is server-side only and never appears here. `oauthProvider` (HEL-514) is the provider a connector of an OAuth brand
 *  signs in through, omitted for every other brand. */
final case class ConnectorBrandResponse(
    id: String,
    displayName: String,
    kind: String,
    transport: String,
    authTypes: Vector[String],
    icon: BrandIconResponse,
    defaultBaseUrl: Option[String],
    oauthProvider: Option[String] = None
)

object ConnectorBrandResponse {
  def fromDomain(brand: ConnectorBrand): ConnectorBrandResponse =
    ConnectorBrandResponse(
      id             = brand.id,
      displayName    = brand.displayName,
      kind           = brand.kind,
      transport      = brand.transport.wire,
      authTypes      = brand.authTypes.map(_.wire),
      icon           = brand.icon match {
        case BrandIcon.Generic(key)   => BrandIconResponse("generic", key)
        case BrandIcon.Logo(assetKey) => BrandIconResponse("logo", assetKey)
      },
      defaultBaseUrl = brand.defaultBaseUrl,
      oauthProvider  = brand.oauthProvider
    )
}

trait ConnectorProtocol extends SprayJsonSupport with DefaultJsonProtocol {
  implicit val connectorFieldDescriptorResponseFormat: RootJsonFormat[ConnectorFieldDescriptorResponse] =
    jsonFormat3(ConnectorFieldDescriptorResponse.apply)
  implicit val connectorMetadataResponseFormat: RootJsonFormat[ConnectorMetadataResponse] =
    jsonFormat7(ConnectorMetadataResponse.apply)
  implicit val brandIconResponseFormat: RootJsonFormat[BrandIconResponse] =
    jsonFormat2(BrandIconResponse.apply)
  implicit val connectorBrandResponseFormat: RootJsonFormat[ConnectorBrandResponse] =
    jsonFormat8(ConnectorBrandResponse.apply)
}
