package com.helio.domain.connectors

import com.helio.domain.features.FeatureFlag

import java.time.LocalDate

/** A brand's tile image: a plain icon key, or a third-party logo asset key. */
sealed trait BrandIcon

object BrandIcon {
  /** A generic icon the frontend maps by key (`globe`, `database`, ...). Unknown keys render a fallback icon. */
  final case class Generic(key: String)   extends BrandIcon
  /** A third-party logo asset shipped under `frontend/src/assets/connector-logos/`. Requires a `LogoUsage.Checked`. */
  final case class Logo(assetKey: String) extends BrandIcon
}

/** The record that a brand's logo usage was checked. Server-side only: never on the wire. */
sealed trait LogoUsage

object LogoUsage {
  case object NoThirdPartyMark extends LogoUsage
  /** `guidelinesUrl` is the brand's published usage guidelines, `checkedOn` the date they were read. */
  final case class Checked(guidelinesUrl: String, checkedOn: LocalDate, notes: String) extends LogoUsage
}

/** One declarative connector brand: a thin config layer over a transport (HEL-2181). Adding a SaaS connector is mostly
 *  one entry here plus its logo asset. `kind` is the source kind a tile creates; `transport` must equal that kind's. */
final case class ConnectorBrand(
    id: String,
    displayName: String,
    kind: String,
    transport: ConnectorTransport,
    authTypes: Vector[ConnectorAuthType],
    icon: BrandIcon,
    defaultBaseUrl: Option[String],
    logoUsage: LogoUsage,
    // HEL-514 D2: the OAuth provider a connector of this brand authenticates through (`google_sheets`); `None` for every other brand.
    oauthProvider: Option[String] = None,
    // HEL-2216 D8: the feature flag that hides this brand's tile while it is off for the caller; `None`: always listed. Server-side only.
    feature: Option[FeatureFlag] = None
)
