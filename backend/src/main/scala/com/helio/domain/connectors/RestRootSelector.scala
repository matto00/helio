package com.helio.domain.connectors

import com.helio.domain.model.RowShape
import org.slf4j.LoggerFactory
import spray.json._

/** [[RestApiConnectorDriver.toRowsEither]]'s body, moved out unchanged to keep the driver within its size budget
 *  (HEL-597). Logs under the driver's own category so the warn line keeps its name. */
private[connectors] object RestRootSelector {
  private val log = LoggerFactory.getLogger(classOf[RestApiConnectorDriver])

  /** `rowShape = None` is today's behaviour, byte for byte. With a row shape (HEL-504 D4) the value found at the selector is shaped by
   *  [[RestRowShape]], and a LAST selector segment that is absent from an object yields zero rows instead of the not-found error (Google
   *  omits `values` for an empty range); a missing intermediate segment or a non-object still fails. */
  def rows(json: JsValue, rootSelector: Option[String], rowShape: Option[RowShape] = None): Either[String, Vector[JsValue]] = {
    val target: Either[String, JsValue] = rootSelector match {
      case None       => Right(json)
      case Some(path) =>
        val segments = path.split("\\.").toVector
        segments.zipWithIndex.foldLeft[Either[String, JsValue]](Right(json)) {
          case (Right(obj: JsObject), (segment, index)) =>
            obj.fields.get(segment) match {
              case Some(next) => Right(next)
              case None if rowShape.isDefined && index == segments.length - 1 => Right(JsArray.empty)
              case None =>
                log.warn(s"REST source rootSelector '$path' did not match the response shape; yielding zero rows")
                Left(s"rootSelector '$path' not found: no field '$segment'")
            }
          case (Right(_), (segment, _)) =>
            log.warn(s"REST source rootSelector '$path' did not match the response shape; yielding zero rows")
            Left(s"rootSelector '$path' not found: '$segment' is not an object")
          case (left @ Left(_), _) => left
        }
    }
    target.flatMap { value =>
      rowShape match {
        case Some(shape) => RestRowShape.rows(value, shape)
        case None =>
          Right(value match {
            case JsArray(elements) => elements.toVector
            case obj: JsObject     => Vector(obj)
            case other             => Vector(other)
          })
      }
    }
  }
}
