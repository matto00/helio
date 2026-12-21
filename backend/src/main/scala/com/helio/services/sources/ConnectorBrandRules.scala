package com.helio.services.sources

import com.helio.domain.connectors.ConnectorBrand
import spray.json._

/** HEL-514 D1: the rules for a connector's stored `config.brand`, checked on the merged config of a create or an update.
 *
 *  A `brand` names a registry brand whose kind equals the connector's kind. When that brand declares an `oauthProvider`, the config must be
 *  `authType: "oauth2"` with that same provider. A generic brand (one whose id is its kind) adds nothing over the kind, so it is not stored. */
object ConnectorBrandRules {

  /** The config to store: `config` with a generic brand id removed, or `Left` with the 400 message. Absent `brand` is always fine. */
  def apply(kind: String, config: JsObject, brands: Vector[ConnectorBrand]): Either[String, JsObject] =
    config.fields.get("brand") match {
      case None => Right(config)
      case Some(JsString(id)) =>
        brands.find(_.id == id) match {
          case None                      => Left(s"config.brand '$id' is not a known brand")
          case Some(b) if b.kind != kind => Left(s"config.brand '$id' is a '${b.kind}' brand and cannot be used on a '$kind' connector")
          case Some(b) if b.id == b.kind => Right(JsObject(config.fields - "brand"))
          case Some(b)                   => providerRule(b, config).map(_ => config)
        }
      case Some(_) => Left("config.brand must be a string")
    }

  private def providerRule(brand: ConnectorBrand, config: JsObject): Either[String, Unit] =
    brand.oauthProvider match {
      case None => Right(())
      case Some(provider) =>
        def text(key: String) = config.fields.get(key).collect { case JsString(s) => s }
        if (!text("authType").contains("oauth2")) Left(s"config.brand '${brand.id}' requires authType 'oauth2'")
        else if (!text("oauthProvider").contains(provider)) Left(s"config.brand '${brand.id}' requires oauthProvider '$provider'")
        else Right(())
    }
}
