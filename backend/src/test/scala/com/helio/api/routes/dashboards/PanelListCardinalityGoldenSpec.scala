package com.helio.api.routes.dashboards

import com.helio.testsupport.{Caller, PanelListCardinalityWorld}
import spray.json._

/** HEL-2091: batching the dropdown cardinality reads leaves every caller's panel-list body byte-identical. The goldens
 *  (own directory `hel2091-dropdown-cardinality-golden/`, the HEL-2081 ones are untouched) were captured on the resolver
 *  BEFORE the change (one read per dropdown) and are compared as exact strings with their status.
 *
 *  The seed (see `PanelListCardinalityWorld`) covers: an eligible present column, a column over the 50 cap (51 distinct,
 *  orphaned), a present non-Structured column, a column of only NULLs, a column of exactly 50 distinct (boundary), two
 *  dropdowns on one Output and column, the same key from two panels, a step node, a root node, a present column with no
 *  snapshot rows and an absent column. Callers: owner, creator-editor, viewer grantee, share token, anonymous, stranger;
 *  worlds: private with grants, public, B's grant revoked (B's Output removed), stranger cases. A shape test pins the
 *  expected orphan flags so no golden can pass vacuously. */
class PanelListCardinalityGoldenSpec extends PanelListCardinalityWorld {

  private val Path = s"/api/dashboards/$CDash/panels?limit=500"

  private def check(world: String, who: String, caller: Caller): (Int, String) = {
    val (code, body) = fetch(caller, Path)
    assertGolden(s"$world-$who", code, body)
    (code, body)
  }

  private def items(body: String): Map[String, JsObject] =
    json(body).fields("items").asInstanceOf[JsArray].elements.map(_.asJsObject)
      .map(o => o.fields("id").convertTo[String] -> o).toMap

  private def orphanedFlags(item: JsObject): Map[String, Boolean] =
    item.fields("config").asJsObject.fields("controls").asInstanceOf[JsArray].elements.map(_.asJsObject).map { c =>
      c.fields("id").convertTo[String] -> c.fields("orphaned").convertTo[Boolean]
    }.toMap

  /** What the cardinality rule must say for every seeded dropdown (true = orphaned). */
  private val Expected: Map[String, Map[String, Boolean]] = Map(
    CPnRoot -> Map("team-ctl" -> false, "many-ctl" -> true, "body-ctl" -> true, "nulls-ctl" -> false, "team-dup-ctl" -> false, "fifty-ctl" -> false),
    CPnRoot2 -> Map("team2-ctl" -> false),
    CPnStep -> Map("s-team-ctl" -> false, "s-many-ctl" -> true),
    CPnEmpty -> Map("e-team-ctl" -> false, "e-ghost-ctl" -> true),
    CPnB -> Map("b-team-ctl" -> false)
  )

  private def assertOrphanFlags(body: String, removed: Set[String]): Unit = {
    val byId = items(body)
    Expected.foreach { case (panel, flags) =>
      if (removed.contains(panel)) byId(panel).fields.get("outputAccess") shouldBe Some(JsString("removed"))
      else withClue(s"panel $panel: ")(orphanedFlags(byId(panel)) shouldBe flags)
    }
  }

  "the private world with grants" should {
    "serve every caller its golden body, with the orphan flags the cardinality rule gives" in {
      seedCardinalityWorld(public = false, bGrant = true, cGrant = true)
      val owner  = check("c1-grants", "owner", Caller.User(userA))
      val editor = check("c1-grants", "creator-editor", Caller.User(userB))
      val viewer = check("c1-grants", "viewer", Caller.User(userC))
      val share  = check("c1-grants", "share", cShareCaller)
      check("c1-grants", "anonymous", Caller.Anonymous)._1 shouldBe 404
      for ((who, (code, body)) <- Seq("owner" -> owner, "editor" -> editor, "viewer" -> viewer, "share" -> share)) withClue(s"$who: ") {
        code shouldBe 200
        assertOrphanFlags(body, Set.empty)
      }
    }
  }

  "the public world" should {
    "serve an anonymous visitor and a share-token holder their golden bodies" in {
      seedCardinalityWorld(public = true, bGrant = true, cGrant = true)
      val anon  = check("c2-public", "anonymous", Caller.Anonymous)
      val share = check("c2-public", "share", cShareCaller)
      Seq(anon, share).foreach { case (code, body) => code shouldBe 200; assertOrphanFlags(body, Set.empty) }
    }
  }

  "the revoked-creator world" should {
    "serve every caller its golden body, with B's Output removed" in {
      seedCardinalityWorld(public = false, bGrant = false, cGrant = true)
      val owner  = check("c3-revoked", "owner", Caller.User(userA))
      check("c3-revoked", "revoked-creator", Caller.User(userB))._1 shouldBe 404
      val viewer = check("c3-revoked", "viewer", Caller.User(userC))
      val share  = check("c3-revoked", "share", cShareCaller)
      check("c3-revoked", "anonymous", Caller.Anonymous)._1 shouldBe 404
      for ((who, (code, body)) <- Seq("owner" -> owner, "viewer" -> viewer, "share" -> share)) withClue(s"$who: ") {
        code shouldBe 200
        assertOrphanFlags(body, Set(CPnB))
      }
    }
  }

  "the stranger cases" should {
    "answer a signed-in non-grantee 404 on a private dashboard" in {
      seedCardinalityWorld(public = false, bGrant = true, cGrant = false)
      check("c4-stranger", "stranger", Caller.User(userC))._1 shouldBe 404
    }

    "answer a signed-in non-grantee 404 on a public dashboard, and serve an anonymous visitor the golden body" in {
      seedCardinalityWorld(public = true, bGrant = false, cGrant = false)
      check("c5-public-stranger", "stranger", Caller.User(userC))._1 shouldBe 404
      val anon = check("c5-public-stranger", "anonymous", Caller.Anonymous)
      anon._1 shouldBe 200
    }
  }

  "the golden files" should {
    "all have existed before this run (a missing golden is written and fails here)" in {
      generated.toArray.toVector shouldBe Vector.empty
    }
  }
}
