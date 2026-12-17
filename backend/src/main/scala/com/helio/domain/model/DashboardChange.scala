package com.helio.domain.model

import java.time.Instant

/** HEL-1575: the newest `output_snapshot_history` capture for one Output bound to a dashboard's panels.
 *  HEL-2172: `settingsUpdatedAt` is when that Output's settings (name or configuration) were last saved, from
 *  `outputs.updated_at`; a pipeline run never moves it. */
final case class DashboardOutputChange(outputId: String, dataUpdatedAt: Option[Instant], settingsUpdatedAt: Instant)

/** HEL-1575: when a dashboard's content last changed and when its panels' Outputs last received new data.
 *  `dataUpdatedAt` is the latest over `outputs`, or None when none has history. */
final case class DashboardChange(
    dashboardId: String,
    contentUpdatedAt: Instant,
    dataUpdatedAt: Option[Instant],
    outputs: Vector[DashboardOutputChange]
)
