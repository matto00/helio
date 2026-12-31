package com.helio.services.sources

import com.helio.domain.model.DataSource
import com.helio.infrastructure.persistence.sources.ColumnsWrite
import com.helio.services.ServiceError

/** HEL-2330: the answers to a read of columns whose save was tried. */
object ColumnReadAnswer {

  val ChangedWhileRead: String = "This source changed while it was being read; try again"

  def refresh(write: ColumnsWrite): Either[ServiceError, DataSource] = write match {
    case ColumnsWrite.Stored(source)      => Right(source)
    case ColumnsWrite.SettingsChanged(_) => Left(ServiceError.Conflict(ChangedWhileRead))
    case ColumnsWrite.NotFound           => Left(ServiceError.NotFound("Data source not found"))
  }

  /** A file source's create: its settings never change, and a row already gone answers with what was inserted. */
  def created(write: ColumnsWrite, inserted: DataSource): DataSource = write match {
    case ColumnsWrite.Stored(source)          => source
    case ColumnsWrite.SettingsChanged(current) => current
    case ColumnsWrite.NotFound               => inserted
  }
}
