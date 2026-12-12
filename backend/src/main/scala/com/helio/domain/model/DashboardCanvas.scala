package com.helio.domain.model

import spray.json._

import java.util.UUID
import scala.util.Try

/** HEL-2029: the optional `canvas` of a dashboard appearance, painted instead of the flat colours when present.
 *  A sealed trait of three kinds: a soft gradient (2..3 hex stops and a direction), a subtle texture and (HEL-2083) an
 *  uploaded image (`uploadId`, a canonical lowercase UUID, and `fit` cover or contain). The wire and
 *  stored shape is one JSON object with a `kind` discriminator; [[DashboardCanvas.decode]] is strict and names the
 *  offending field (nothing is clamped or coerced), [[DashboardCanvas.decodeLenient]] reads a stored value that no
 *  longer parses as absent. Hex stops are stored lowercase. */
sealed trait DashboardCanvas

object DashboardCanvas {
  final case class Gradient(stops: Vector[String], direction: String) extends DashboardCanvas
  final case class Texture(texture: String)                           extends DashboardCanvas
  /** HEL-2083: an uploaded image, referenced by the bare canonical lowercase UUID of its `image_uploads` row (never a URL). */
  final case class Image(uploadId: String, fit: String)               extends DashboardCanvas

  val Fits: Vector[String]       = Vector("cover", "contain")
  val Directions: Vector[String] = Vector("to-bottom", "to-right", "to-bottom-right", "to-top-right", "radial")
  val Textures: Vector[String]   = Vector("grain", "paper")
  val MinStops: Int              = 2
  val MaxStops: Int              = 3

  private val Hex = "^#[0-9a-fA-F]{6}$".r

  private val GradientKeys = Set("kind", "stops", "direction")
  private val TextureKeys  = Set("kind", "texture")
  private val ImageKeys    = Set("kind", "uploadId", "fit")

  def decode(js: JsValue): Either[String, DashboardCanvas] = js match {
    case JsObject(fields) =>
      fields.get("kind") match {
        case Some(JsString("gradient")) => decodeGradient(fields)
        case Some(JsString("texture"))  => decodeTexture(fields)
        case Some(JsString("image"))    => decodeImage(fields)
        case _                          => Left("canvas.kind must be \"gradient\", \"texture\" or \"image\"")
      }
    case _ => Left("canvas must be an object")
  }

  /** A stored canvas that no longer parses reads as absent (fail closed to the flat colour or the default). */
  def decodeLenient(js: JsValue): Option[DashboardCanvas] = decode(js).toOption

  def encode(canvas: DashboardCanvas): JsObject = canvas match {
    case Gradient(stops, direction) =>
      JsObject("kind" -> JsString("gradient"), "stops" -> JsArray(stops.map(JsString(_))), "direction" -> JsString(direction))
    case Texture(texture) =>
      JsObject("kind" -> JsString("texture"), "texture" -> JsString(texture))
    case Image(uploadId, fit) =>
      JsObject("kind" -> JsString("image"), "uploadId" -> JsString(uploadId), "fit" -> JsString(fit))
  }

  private def decodeImage(fields: Map[String, JsValue]): Either[String, DashboardCanvas] =
    unknownKey(fields, ImageKeys, "image") match {
      case Some(error) => Left(error)
      case None =>
        for {
          uploadId <- fields.get("uploadId") match {
            case Some(JsString(s)) if isCanonicalUuid(s) => Right(s)
            case _ => Left("canvas.uploadId must be the canonical lowercase UUID of an upload, not a URL")
          }
          fit <- fields.get("fit") match {
            case Some(JsString(f)) if Fits.contains(f) => Right(f)
            case _                                      => Left(s"canvas.fit must be one of ${Fits.mkString(", ")}")
          }
        } yield Image(uploadId, fit)
    }

  private def isCanonicalUuid(s: String): Boolean =
    Try(UUID.fromString(s)).toOption.exists(_.toString == s)

  private def unknownKey(fields: Map[String, JsValue], allowed: Set[String], kindName: String): Option[String] =
    fields.keys.toVector.sorted.collectFirst { case key if !allowed.contains(key) =>
      if (kindName == "gradient" && key == "texture") "canvas.texture is not allowed on a gradient"
      else if (kindName == "texture" && (key == "stops" || key == "direction")) s"canvas.$key is not allowed on a texture"
      else s"canvas.$key is not a known field"
    }

  private def decodeGradient(fields: Map[String, JsValue]): Either[String, DashboardCanvas] =
    unknownKey(fields, GradientKeys, "gradient") match {
      case Some(error) => Left(error)
      case None =>
        for {
          stops     <- decodeStops(fields.get("stops"))
          direction <- decodeDirection(fields.get("direction"))
        } yield Gradient(stops, direction)
    }

  private def decodeStops(value: Option[JsValue]): Either[String, Vector[String]] = value match {
    case Some(JsArray(elements)) if elements.size >= MinStops && elements.size <= MaxStops =>
      elements.foldLeft[Either[String, Vector[String]]](Right(Vector.empty)) {
        case (Left(e), _)                                 => Left(e)
        case (Right(acc), JsString(s)) if Hex.matches(s) => Right(acc :+ s.toLowerCase)
        case (Right(_), _)                                => Left("canvas.stops must each be a #rrggbb hex colour")
      }
    case _ => Left(s"canvas.stops must be an array of $MinStops to $MaxStops hex colours")
  }

  private def decodeDirection(value: Option[JsValue]): Either[String, String] = value match {
    case Some(JsString(d)) if Directions.contains(d) => Right(d)
    case _ => Left(s"canvas.direction must be one of ${Directions.mkString(", ")}")
  }

  private def decodeTexture(fields: Map[String, JsValue]): Either[String, DashboardCanvas] =
    unknownKey(fields, TextureKeys, "texture") match {
      case Some(error) => Left(error)
      case None =>
        fields.get("texture") match {
          case Some(JsString(t)) if Textures.contains(t) => Right(Texture(t))
          case _                                          => Left(s"canvas.texture must be one of ${Textures.mkString(", ")}")
        }
    }
}
