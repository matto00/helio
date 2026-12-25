package com.helio.domain.connectors

import com.helio.services.sources.formats.ObjectFormat

/** HEL-583 D1: how a source's `objectKey` names objects when it names more than one. Absent from a config = the one object of that exact name. */
sealed trait ObjectMatch

object ObjectMatch {
  case object Prefix extends ObjectMatch
  case object Glob   extends ObjectMatch

  val InvalidMessage: String = "objectMatch must be \"prefix\" or \"glob\""

  /** `Right(None)` for a single-object source; any value but `prefix` and `glob` is a `Left`, never "one object". */
  def parse(raw: Option[String]): Either[String, Option[ObjectMatch]] = raw match {
    case None           => Right(None)
    case Some("prefix") => Right(Some(Prefix))
    case Some("glob")   => Right(Some(Glob))
    case Some(_)        => Left(InvalidMessage)
  }

  /** The create-time and read-time check of a config's `objectMatch` and `format`, after its `objectKey` was found non-empty and short enough: a
   *  single object's format comes from the explicit value or its name; a prefix or pattern has no name to tell it from, so only an explicit value is
   *  checked here and each listed object's name is checked after listing. */
  def validateFormat(objectMatch: Option[String], format: Option[String], objectKey: String): Either[String, Unit] =
    parse(objectMatch).flatMap {
      case None => ObjectFormat.resolve(format, objectKey).map(_ => ())
      case Some(_) =>
        if (format.exists(_.trim.nonEmpty)) ObjectFormat.resolve(format, objectKey).map(_ => ()) else Right(())
    }
}
