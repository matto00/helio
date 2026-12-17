package com.helio.infrastructure.persistence.panels

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.ast.{FieldSymbol, Select}
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID

/** HEL-1588 structural guard: a column of the `panels` table that a panel config can populate but that is missing
 *  from `PanelRepository.configColumnsOf` is silently NOT written by the single PATCH or the batch config patch (it
 *  keeps its old value). That already bit `output_id`, `form_config`, `output_controls`, `group_config` and
 *  `image_caption`. This derives the table's columns from the Slick definition, so a new column fails here until it
 *  is either added to the tuple or named in the non-config allow-list below. */
class TypedConfigColumnsGuardSpec extends AnyWordSpec with Matchers {

  private val NonConfigColumns =
    Set("id", "dashboard_id", "title", "created_by", "created_at", "last_updated", "appearance", "owner_id", "kind")

  private def nameOf(rep: Rep[_]): String = rep.toNode match {
    case Select(_, f: FieldSymbol) => f.name
    case other                     => fail(s"not a plain column: $other")
  }

  private val table = TableQuery[PanelRepository.PanelTable].baseTableRow

  private val allColumns: Set[String] = table.create_*.map(_.name).toSet

  private val tupleColumns: Set[String] =
    PanelRepository.configColumnsOf(table).productIterator.map(c => nameOf(c.asInstanceOf[Rep[_]])).toSet

  "PanelRepository.configColumnsOf" should {
    "list every panels column that is not an explicitly non-config column" in {
      val missing = allColumns -- NonConfigColumns -- tupleColumns
      withClue(s"panels columns missing from configColumnsOf/configColumnValuesOf (PATCH would silently drop them): ") {
        missing shouldBe empty
      }
    }
    "list no column outside the panels table or inside the non-config allow-list" in {
      (tupleColumns -- allColumns) shouldBe empty
      (tupleColumns intersect NonConfigColumns) shouldBe empty
    }
    "have a values tuple of the same arity as the column tuple" in {
      val row = PanelRepository.PanelRow(
        "i", "d", "t", "c", Instant.EPOCH, Instant.EPOCH, null, UUID.randomUUID(),
        None, None, None, None, None, None, None, None, "text"
      )
      PanelRepository.configColumnValuesOf(row).productArity shouldBe PanelRepository.configColumnsOf(table).productArity
    }
  }
}
