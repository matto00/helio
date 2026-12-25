package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{RestApiConfig, RowShape}
import org.slf4j.LoggerFactory
import spray.json._

/** The rows a read built, and how many rows the reply holds. For a shaped read `rows` is at most the row limit and `available` is the reply's
 *  own count; for a read without a row shape `rows` is every row. */
private[helio] final case class RowsRead(rows: Vector[JsValue], available: Long)

private[helio] object RowsRead {
  val Empty: RowsRead = RowsRead(Vector.empty, 0L)
}

/** [[RestApiConnectorDriver.toRowsEither]]'s body, moved out unchanged to keep the driver within its size budget
 *  (HEL-597). Logs under the driver's own category so the warn line keeps its name. */
private[helio] object RestRootSelector {
  private val log = LoggerFactory.getLogger(classOf[RestApiConnectorDriver])

  /** `rowShape = None` is today's behaviour, byte for byte. With a row shape (HEL-504 D4) the value found at the selector is shaped by
   *  [[RestRowShape]], and a LAST selector segment that is absent from an object yields zero rows instead of the not-found error (Google
   *  omits `values` for an empty range); a missing intermediate segment or a non-object still fails. Every row of the reply is built. */
  def rows(json: JsValue, rootSelector: Option[String], rowShape: Option[RowShape] = None): Either[String, Vector[JsValue]] =
    bounded(json, rootSelector, rowShape, Int.MaxValue).map(_.rows)

  /** The rows a read of `config` builds: with a row shape and no paging, the source's row cap (a stored one out of range is an error, never
   *  clamped), so inference and preview see the rows a run reads; otherwise every row. */
  def read(json: JsValue, config: RestApiConfig): Either[String, RowsRead] =
    config.rowShape match {
      case Some(_) if config.pagination.isEmpty => SourceReadLimits.configRowCap(config).flatMap(bounded(json, config.rootSelector, config.rowShape, _))
      case _                                    => bounded(json, config.rootSelector, config.rowShape, Int.MaxValue)
    }

  /** [[rows]] building at most `maxRows` rows of a shaped value. A read without a row shape ignores `maxRows` (the caller truncates).
   *  `readerName` names the reader in the mismatch WARN and `onMismatch` says what that reader then does (a webhook delivery reuses this
   *  selector and is refused, HEL-604). */
  def bounded(
      json: JsValue,
      rootSelector: Option[String],
      rowShape: Option[RowShape],
      maxRows: Int,
      readerName: String = "REST source",
      onMismatch: String = "yielding zero rows"
  ): Either[String, RowsRead] = {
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
                log.warn(s"$readerName rootSelector '$path' did not match the response shape; $onMismatch")
                Left(s"rootSelector '$path' not found: no field '$segment'")
            }
          case (Right(_), (segment, _)) =>
            log.warn(s"$readerName rootSelector '$path' did not match the response shape; $onMismatch")
            Left(s"rootSelector '$path' not found: '$segment' is not an object")
          case (left @ Left(_), _) => left
        }
    }
    target.flatMap { value =>
      rowShape match {
        case Some(shape) => RestRowShape.rows(value, shape, maxRows)
        case None =>
          val all = value match {
            case JsArray(elements) => elements.toVector
            case obj: JsObject     => Vector(obj)
            case other             => Vector(other)
          }
          Right(RowsRead(all, all.size.toLong))
      }
    }
  }
}
