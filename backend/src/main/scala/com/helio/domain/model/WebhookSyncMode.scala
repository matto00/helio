package com.helio.domain.model

/** HEL-606 design D1: a webhook source's sync mode. `incremental` is the one stored value; `replace`, the default, is stored and answered as
 *  absent, so there is one stored form. */
object WebhookSyncMode {
  val Replace: String     = "replace"
  val Incremental: String = "incremental"

  val InvalidMessage: String = s"""syncMode must be "$Replace" or "$Incremental""""

  /** The stored form of a wire value. */
  def stored(raw: Option[String]): Either[String, Option[String]] = raw match {
    case None | Some(Replace) => Right(None)
    case Some(Incremental)    => Right(Some(Incremental))
    case Some(_)              => Left(InvalidMessage)
  }
}
