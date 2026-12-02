package com.helio.domain.connectors

import org.slf4j.LoggerFactory
import spray.json._

/** [[RestApiConnectorDriver.toRowsEither]]'s body, moved out unchanged to keep the driver within its size budget
 *  (HEL-597). Logs under the driver's own category so the warn line keeps its name. */
private[connectors] object RestRootSelector {
  private val log = LoggerFactory.getLogger(classOf[RestApiConnectorDriver])

  def rows(json: JsValue, rootSelector: Option[String]): Either[String, Vector[JsValue]] = {
    val target: Either[String, JsValue] = rootSelector match {
      case None       => Right(json)
      case Some(path) =>
        val segments = path.split("\\.").toVector
        segments.foldLeft[Either[String, JsValue]](Right(json)) {
          case (Right(obj: JsObject), segment) =>
            obj.fields.get(segment) match {
              case Some(next) => Right(next)
              case None =>
                log.warn(s"REST source rootSelector '$path' did not match the response shape; yielding zero rows")
                Left(s"rootSelector '$path' not found: no field '$segment'")
            }
          case (Right(_), segment) =>
            log.warn(s"REST source rootSelector '$path' did not match the response shape; yielding zero rows")
            Left(s"rootSelector '$path' not found: '$segment' is not an object")
          case (left @ Left(_), _) => left
        }
    }
    target.map {
      case JsArray(elements) => elements.toVector
      case obj: JsObject     => Vector(obj)
      case other             => Vector(other)
    }
  }
}
