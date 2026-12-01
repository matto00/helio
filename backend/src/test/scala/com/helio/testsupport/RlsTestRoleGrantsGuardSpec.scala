package com.helio.testsupport

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.file.{Files, Path, Paths}
import java.util.regex.Pattern
import scala.jdk.CollectionConverters._

/** HEL-1915: an RLS harness gives its app-path test role EXECUTE on functions through [[RlsTestRoleGrants]] only.
  *
  * The guard scans the source text of every file under `backend/src/test/scala` and reports, with file and line:
  *   (a) a `GRANT EXECUTE ... TO <role>` for any role other than `helio_privileged`;
  *   (b) per role: an `... ON ALL TABLES IN SCHEMA public TO <role>` (other than `helio_privileged`) in a file with no
  *       `RlsTestRoleGrants.` call whose argument text names that role.
  *
  * Known limits. It matches argument text, not values: a helper call whose variable has a different name than the role
  * identifier in the table grant is reported (fails closed). A call that is never executed is not detected; the harness
  * runs recorded for HEL-1915 cover that. Only `ON ALL TABLES IN SCHEMA public` grants are detected: a per-table
  * `GRANT SELECT ON <table> TO <role>` to a test role is not (none exists today). `RlsTestRoleGrants.scala` and this file are excluded by name.
  */
class RlsTestRoleGrantsGuardSpec extends AnyWordSpec with Matchers {
  private val Privileged = "helio_privileged"

  // Patterns are built by concatenation so this file's own literals never match them.
  private val ExecuteGrant = ("(?i)GRANT\\s+EXEC" + "UTE\\b[^\"]*?\\bTO\\s+([^\"]+)").r
  private val TableGrant   = ("(?i)ON ALL TABLES IN SCHEMA public\\s+TO\\s+([^\"]+)").r
  private val HelperCall   = "RlsTestRoleGrants\\.(?:grantAndProve|grantFunctionExecute)\\(([^)]*)\\)".r

  private def roles(list: String): Seq[String] =
    list.split(',').toSeq.map(_.trim.stripPrefix("$").stripPrefix("{").stripSuffix("}")).filter(_.nonEmpty)

  private def lineOf(text: String, index: Int): Int = text.substring(0, index).count(_ == '\n') + 1

  /** Violations in one file's text, each prefixed with `name:line`. */
  def violations(name: String, text: String): Seq[String] = {
    val raw = ExecuteGrant.findAllMatchIn(text).toSeq.flatMap { m =>
      roles(m.group(1)).filterNot(_ == Privileged).map { role =>
        s"$name:${lineOf(text, m.start)}: raw EXECUTE grant to test role '$role'; use RlsTestRoleGrants.grantAndProve"
      }
    }
    val callArgs = HelperCall.findAllMatchIn(text).map(_.group(1)).toSeq
    val missing = TableGrant.findAllMatchIn(text).toSeq.flatMap { m =>
      roles(m.group(1)).filterNot(_ == Privileged).filterNot { role =>
        val named = ("\\b" + Pattern.quote(role) + "\\b").r
        callArgs.exists(arg => named.findFirstIn(arg).isDefined)
      }.map { role =>
        s"$name:${lineOf(text, m.start)}: table grant to '$role' with no RlsTestRoleGrants call naming it"
      }
    }
    raw ++ missing
  }

  private def scalaFiles(root: Path): Seq[Path] =
    Files.walk(root).iterator().asScala.filter(_.toString.endsWith(".scala")).toSeq

  private val Excluded = Set("RlsTestRoleGrants.scala", "RlsTestRoleGrantsGuardSpec.scala")

  "RlsTestRoleGrantsGuard" should {
    "pass on every harness in backend/src/test/scala" in {
      val root = Paths.get("src/test/scala")
      Files.isDirectory(root) shouldBe true
      val files = scalaFiles(root).filterNot(p => Excluded(p.getFileName.toString))
      files.size should be > 100
      val found = files.flatMap(p => violations(root.relativize(p).toString, new String(Files.readAllBytes(p), "UTF-8")))
      found shouldBe empty
    }

    "flag a raw EXECUTE grant to a test role" in {
      val src = "stmt.execute(\"GRANT EXEC" + "UTE ON ALL FUNCTIONS IN SCHEMA public TO helio_app_test\")"
      violations("F.scala", src).mkString should include("F.scala:1")
    }

    "flag a lowercase raw EXECUTE grant and a lowercase table grant" in {
      val raw = "stmt.execute(\"grant exec" + "ute on all functions in schema public to helio_app_test\")"
      violations("F.scala", raw).mkString should include("raw EXECUTE grant")
      val table = "stmt.execute(\"grant select on all tables in schema public to helio_app_test\")"
      violations("F.scala", table).mkString should include("'helio_app_test'")
    }

    "allow an EXECUTE grant to helio_privileged" in {
      val src = "stmt.execute(\"GRANT EXEC" + "UTE ON FUNCTION f(TEXT) TO helio_privileged\")"
      violations("F.scala", src) shouldBe empty
    }

    "flag a table grant with no helper call" in {
      val src = "stmt.execute(\"GRANT SELECT ON ALL TABLES IN SCHEMA public TO helio_app_test\")"
      violations("F.scala", src).mkString should include("'helio_app_test'")
    }

    "accept a table grant covered by a helper call naming the role" in {
      val src = "stmt.execute(\"GRANT SELECT ON ALL TABLES IN SCHEMA public TO helio_app_test\")\n" +
        "RlsTestRoleGrants.grantAndProve(stmt.getConnection, \"helio_app_test\")"
      violations("F.scala", src) shouldBe empty
    }

    "require a helper call for every role of a comma-separated grant" in {
      val grant = "s.execute(\"GRANT SELECT ON ALL TABLES IN SCHEMA public TO rls_app, rls_owner\")\n"
      val app   = "RlsTestRoleGrants.grantAndProve(s.getConnection, \"rls_app\")"
      val owner = "\nRlsTestRoleGrants.grantAndProve(s.getConnection, \"rls_owner\")"
      violations("F.scala", grant + app).mkString should (include("'rls_owner'") and not include "'rls_app'")
      violations("F.scala", grant + app + owner) shouldBe empty
    }

    "match an interpolated role by its identifier" in {
      val grant = "stmt.execute(s\"GRANT SELECT ON ALL TABLES IN SCHEMA public TO $roleName\")\n"
      violations("F.scala", grant).mkString should include("'roleName'")
      violations("F.scala", grant + "RlsTestRoleGrants.grantAndProve(stmt.getConnection, roleName)") shouldBe empty
    }
  }
}
