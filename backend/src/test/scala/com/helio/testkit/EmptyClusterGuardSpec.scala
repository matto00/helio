package com.helio.testkit

import com.helio.testkit.EmptyClusterGuard.Entry
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2301: the rules of [[EmptyClusterGuard]] on planted sources, and the scan of the real tree. */
class EmptyClusterGuardSpec extends AnyWordSpec with Matchers {
  import EmbeddedPostgresStartGuard.{read, rel, scalaSources}

  // Spelled by concatenation so this file does not itself match the patterns the guards enforce.
  private val Epg        = "Embedded" + "Postgres"
  private val Ver        = "Verified" + Epg
  private val emptyStart = s"val pg = $Ver.startEmpty($Epg.builder())"
  private val copyStart  = s"val pg = $Ver.start($Epg.builder())"
  private val Fly        = "Fly" + "way"
  private val staged     = s"$Fly.configure()" + ".target(\"93\").load().migrate()"

  private def check(source: String, listed: Map[String, Entry] = Map.empty): String =
    EmptyClusterGuard.violations(Map("A.scala" -> source), listed, Map.empty).mkString("\n")

  private val listedA = Map("A.scala" -> Entry("tests a migration"))
  private val mixedA  = Map("A.scala" -> Entry("tests a migration", Some("compares the two")))

  "EmptyClusterGuard" should {
    "reject an empty cluster that is not listed, and a list entry that is out of date" in {
      check(emptyStart) should include("not in EmptyClusterList")
      check(copyStart, listedA) should include("does not call startEmpty")
      check(emptyStart, listedA) shouldBe empty
    }

    "reject a staged migration whose database came from the default start" in {
      check(s"$copyStart\n$staged") should include("on a copy that migration does nothing")
      check(s"$copyStart\nval c = $Fly.configure(); version.foreach(c" + ".target)") should include("on a copy that migration does nothing")
      check(s"$emptyStart\n$staged", listedA) shouldBe empty
      check(s"// $staged\n$copyStart") shouldBe empty
      check("client.target(\"x\")") shouldBe empty
    }

    "reject a file that mixes both starts, unless its entry says why" in {
      check(s"$emptyStart\n$copyStart\n$staged", listedA) should include("calls both")
      check(s"$emptyStart\n$copyStart", mixedA) shouldBe empty
      check(emptyStart, mixedA) should include("drop its alsoCopies reason")
    }

    "accept a staging support file only while the files that start its database are empty starts" in {
      val sources   = Map("Support.scala" -> staged, "A.scala" -> emptyStart)
      val startedBy = Map("Support.scala" -> Seq("A.scala"))
      EmptyClusterGuard.violations(sources, listedA, startedBy) shouldBe empty
      EmptyClusterGuard.violations(sources.updated("A.scala", copyStart), Map.empty, startedBy).mkString should include("its starting file")
      EmptyClusterGuard.violations(sources.updated("Support.scala", ""), listedA, startedBy).mkString should include("stages no migration")
    }

    "find no unlisted, stale or staged-on-a-copy test source in the tree" in {
      val sources = scalaSources.map(p => rel(p) -> read(p)).toMap
      sources.size should be > 100
      val bad = EmptyClusterGuard.violations(sources, EmptyClusterList.files, EmptyClusterList.startedBy)
      withClue(s"${bad.mkString("\n")}\n") { bad shouldBe empty }
    }
  }
}
