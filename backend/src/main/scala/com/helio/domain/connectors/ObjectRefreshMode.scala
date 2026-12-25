package com.helio.domain.connectors

/** HEL-587 D1: what a refresh or run of a prefix or glob source reads again. `Same` (absent or `"same"`) is every matching object; `Newest` is the one
 *  matching object written last (`ObjectSelection`). A single-object source has nothing to choose from, so it is always `Same`. */
sealed trait ObjectRefreshMode

object ObjectRefreshMode {
  case object Same   extends ObjectRefreshMode
  case object Newest extends ObjectRefreshMode

  val InvalidMessage: String          = "refreshMode must be \"same\" or \"newest\""
  val NeedsObjectMatchMessage: String = "refreshMode \"newest\" needs a prefix or a pattern: set objectMatch"

  /** Any value but `same` and `newest` is a `Left`, never another mode. */
  def parse(raw: Option[String]): Either[String, ObjectRefreshMode] = raw match {
    case None | Some("same") => Right(Same)
    case Some("newest")      => Right(Newest)
    case Some(_)             => Left(InvalidMessage)
  }

  /** The stored and answered form of a wire value: `same` is stored as absent, so there is one stored form; anything else is kept as sent. */
  def stored(raw: Option[String]): Option[String] = raw.filterNot(_ == "same")

  /** The create-time and read-time check of a config's `refreshMode` against its `objectMatch`. */
  def validate(refreshMode: Option[String], objectMatch: Option[String]): Either[String, Unit] =
    for {
      matching <- ObjectMatch.parse(objectMatch)
      mode     <- parse(refreshMode)
      _        <- Either.cond(mode == Same || matching.isDefined, (), NeedsObjectMatchMessage)
    } yield ()
}
