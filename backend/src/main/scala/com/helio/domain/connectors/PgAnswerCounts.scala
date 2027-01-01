package com.helio.domain.connectors

import scala.collection.mutable

/** HEL-2346: the totals of one connection's answers that have a limit. Each method answers false when the limit is passed. */
private[connectors] final class PgAnswerCounts(limits: PgAnswerLimits) {

  private var batch     = 0L
  private var rowCost   = 0L
  private var keptRead  = 0L
  private var keptOther = 0L
  private var paused    = false
  private var settings  = 0L
  private val settingSizes = mutable.Map.empty[String, Long]

  /** A row of `columns` cells holding `cellBytes`, as the driver counts a batch. */
  def row(totals: PgAnswerTotals, cellBytes: Long, columns: Int): Boolean = {
    batch += cellBytes
    rowCost += PgAnswerLimits.rowCost(columns)
    batch <= totals.batchBytes && rowCost <= totals.rowCostBytes
  }

  def keep(ofRead: Boolean, totals: PgAnswerTotals, bytes: Long): Boolean = {
    val total = (if (ofRead) keptRead else keptOther) + bytes
    if (ofRead) keptRead = total else keptOther = total
    total <= totals.keptBytes
  }

  /** A setting of `size` stated bytes counts when it is new or longer than before. */
  def setting(name: String, size: Long): Boolean =
    if (settingSizes.get(name).exists(size <= _)) true
    else {
      settings += PgAnswerLimits.SettingBytes + PgAnswerLimits.SettingPerByte * size
      settingSizes.update(name, size)
      settings <= limits.settingsBytes
    }

  def settingsTotal: Long = settings

  /** The answer's portal is only paused: its kept messages stay counted past the ready-for-query. */
  def pausedPortal(): Unit = paused = true

  def ready(ofRead: Boolean): Unit = {
    batch = 0
    rowCost = 0
    if (!paused) {
      if (ofRead) keptRead = 0 else keptOther = 0
    }
    paused = false
  }

  /** A statement of a read opens: its kept messages are counted from nothing. An earlier one that stopped while paused left a total. */
  def newStatement(): Unit = keptRead = 0
}
