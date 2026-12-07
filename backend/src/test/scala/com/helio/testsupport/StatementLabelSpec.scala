package com.helio.testsupport

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2003: the statement-label function and the multiset diff must be failable: a label comes from the
 *  SQL text actually executed (Slick's quoted identifiers and aliases included), and an unexpected
 *  or vanished statement is NAMED in the failure message. */
class StatementLabelSpec extends AnyWordSpec with Matchers {

  "StatementLabel.of" should {
    "label a Slick-generated select by its leading table and projected columns, stripping quotes and aliases" in {
      StatementLabel.of("""select x2."id", x2."name", x2."config" from "outputs" x2 where x2."id" = ?""") shouldBe
        "select outputs(id,name,config)"
    }
    "strip a schema qualifier" in {
      StatementLabel.of("""select x2."id" from "public"."outputs" x2 where x2."id" = ?""") shouldBe "select outputs(id)"
    }
    "collapse whitespace and case" in {
      StatementLabel.of("SELECT a\n  FROM   Output_History_Points   WHERE x = ?") shouldBe "select output_history_points(a)"
    }
    "call a projection of more than three columns a whole-row read" in {
      StatementLabel.of("""select x2."id", x2."a", x2."b", x2."c" from "outputs" x2""") shouldBe "select outputs(row)"
    }
    "tell an aggregate, an exists and a single column apart from a row read of the same table" in {
      StatementLabel.of("""select min("captured_at") from "output_snapshot_history" where "output_id" = '1'""") shouldBe
        "select output_snapshot_history(min)"
      StatementLabel.of("""select count(1) from "panels" where ("dashboard_id" = '1')""") shouldBe "select panels(count)"
      StatementLabel.of("""select exists(select "resource_type", "role" from "resource_permissions" where "x" = 1)""") shouldBe
        "select resource_permissions(exists)"
      StatementLabel.of("""select "config" from "outputs" where "id" = '1'""") shouldBe "select outputs(config)"
    }
    "label hand-written SQL with an alias-qualified column and a join by its leading table" in {
      StatementLabel.of("SELECT o.id FROM outputs o JOIN pipelines pl ON pl.id = o.pipeline_id WHERE o.id = ANY(?)") shouldBe
        "select outputs(id)"
    }
    "label set_config by the function" in {
      StatementLabel.of("SELECT set_config('app.current_user_id', ?, true)") shouldBe "set_config"
    }
    "label insert, update and delete by their table" in {
      StatementLabel.of("""insert into "outputs" ("id") values (?)""") shouldBe "insert outputs"
      StatementLabel.of("""update "outputs" set "name" = ? where "id" = ?""") shouldBe "update outputs"
      StatementLabel.of("""delete from "outputs" where "id" = ?""") shouldBe "delete outputs"
    }
    "label a with-query by the first table it reads" in {
      StatementLabel.of("""with c as (select 1 from "panels" p) select * from c""") shouldBe "with panels"
    }
    "keep an unrecognised statement visible by its bounded prefix" in {
      StatementLabel.of("vacuum analyze outputs") shouldBe "other: vacuum analyze outputs"
    }
    "label a missing statement text as <unknown>" in {
      StatementLabel.of("") shouldBe "<unknown>"
    }
  }

  "StatementLabel.problems" should {
    val observed = Vector(
      Observed("app", """select x2."id" from "outputs" x2 where x2."id" = ?"""),
      Observed("priv", """select x2."id" from "output_history" x2 where x2."output_id" = ?""")
    )
    val expectedBoth = Vector("app:select outputs(id)", "priv:select output_history(id)")

    "report nothing for an exact multiset match" in {
      StatementLabel.problems(observed, expectedBoth.reverse, exact = true) shouldBe empty
    }
    "name an unexpected statement with its raw SQL" in {
      val extra = observed :+ Observed("app", """select y."id" from "secret_table" y""")
      val msgs  = StatementLabel.problems(extra, expectedBoth, exact = true)
      msgs should have size 1
      msgs.head should include("unexpected")
      msgs.head should include("app:select secret_table(id)")
      msgs.head should include("""from "secret_table" y""")
    }
    "name a missing statement on an exact check" in {
      val msgs = StatementLabel.problems(observed, expectedBoth :+ "app:select panels(row)", exact = true)
      msgs should have size 1
      msgs.head should include("missing")
      msgs.head should include("app:select panels(row)")
    }
    "not report a missing statement on a sub-multiset check" in {
      StatementLabel.problems(observed, expectedBoth :+ "app:select panels(row)", exact = false) shouldBe empty
    }
    "treat a repeated label as a multiset: one expected copy does not cover two observed" in {
      val twice = observed :+ observed.head
      val msgs  = StatementLabel.problems(twice, expectedBoth, exact = false)
      msgs should have size 1
      msgs.head should include("app:select outputs(id)")
    }
    "distinguish the same statement run on the other pool" in {
      val msgs = StatementLabel.problems(observed, Vector("priv:select outputs(id)", "priv:select output_history(id)"), exact = true)
      msgs should have size 2
    }
  }
}
