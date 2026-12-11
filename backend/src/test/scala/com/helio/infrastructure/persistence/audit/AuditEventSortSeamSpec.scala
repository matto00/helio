package com.helio.infrastructure.persistence.audit

import com.helio.api.routes.audit.AuditSortFixtures
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-2047 design.md D2/D6: the allow-list in `AuditEventSort`, the shared fixture
 *  `shared-test-fixtures/audit-sort/sort-options.json` and the enums of
 *  `schemas/audit/audit-events-list-query.schema.json` must be one list, and the server's label maps
 *  (`AuditEventLabels`) must equal `labels.json` (the web client's own test pins the same file). Adding a value on one
 *  side only turns one of these red. */
class AuditEventSortSeamSpec extends AnyWordSpec with Matchers {

  private val schema: JsObject =
    new String(Files.readAllBytes(Paths.get("../schemas/audit/audit-events-list-query.schema.json")), "UTF-8").parseJson.asJsObject

  private def enumOf(param: String): Vector[String] =
    schema.fields("properties").asJsObject.fields(param).asJsObject.fields("enum").asInstanceOf[JsArray].elements.map(_.asInstanceOf[JsString].value)

  "AuditEventSort" should {
    "list exactly the fixture's sorts and directions, in the same order" in {
      AuditEventSort.allowedSorts shouldBe AuditSortFixtures.Sorts
      AuditEventSort.allowedDirections shouldBe AuditSortFixtures.Directions
    }

    "match the schema enums" in {
      enumOf("sort") shouldBe AuditSortFixtures.Sorts
      enumOf("direction") shouldBe AuditSortFixtures.Directions
    }

    "default to createdAt desc when neither parameter is sent" in {
      AuditEventSort.fromQuery(Nil, Nil).map(s => (s.field.wire, s.direction.wire)) shouldBe Right(("createdAt", "desc"))
    }

    "parse every fixture pair" in {
      for (s <- AuditSortFixtures.Sorts; d <- AuditSortFixtures.Directions)
        AuditEventSort.fromQuery(Seq(s), Seq(d)).map(x => (x.field.wire, x.direction.wire)) shouldBe Right((s, d))
    }

    "reject unknown, empty, wrong-case and repeated values, naming the parameter and the allowed values" in {
      Seq(Seq("metadata"), Seq(""), Seq("Action"), Seq("action", "source")).foreach { v =>
        val msg = AuditEventSort.fromQuery(v, Nil).left.getOrElse(fail(s"accepted sort=$v"))
        msg should include("sort")
        AuditSortFixtures.Sorts.foreach(x => msg should include(x))
      }
      Seq(Seq("descending"), Seq(""), Seq("ASC"), Seq("asc", "desc")).foreach { v =>
        val msg = AuditEventSort.fromQuery(Nil, v).left.getOrElse(fail(s"accepted direction=$v"))
        msg should include("direction")
        AuditSortFixtures.Directions.foreach(x => msg should include(x))
      }
    }
  }

  "AuditEventLabels" should {
    "equal the labels fixture (actions and actors)" in {
      AuditEventLabels.actions shouldBe AuditSortFixtures.actionLabels
      AuditEventLabels.actors shouldBe AuditSortFixtures.actorLabels
    }
  }
}
