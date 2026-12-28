package com.helio.testkit

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.collection.immutable.ListMap

/** HEL-2301: a copy of the prepared cluster equals a database migrated from empty, and the comparison
 *  reports a difference planted in a copy. */
class PreparedClusterEqualitySpec extends AnyWordSpec with Matchers {

  /** Sections that hold nothing in either database today. A new row in one makes this list stale. */
  private val EmptySections = Set("role-and-database-settings", "views", "comments")

  /** Both databases, migrated the way specs do it (a no-op on the copy). */
  private def dumpOf(pg: EmbeddedPostgres, plant: Seq[String] = Nil): ListMap[String, Vector[String]] =
    try {
      PreparedCluster.migrateFrom("classpath:db/migration")(pg)
      if (plant.nonEmpty) {
        val connection = pg.getPostgresDatabase.getConnection
        try plant.foreach(sql => connection.createStatement().execute(sql))
        finally connection.close()
      }
      CatalogDump(pg)
    } finally pg.close()

  private def copy(plant: String*): ListMap[String, Vector[String]] =
    dumpOf(VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder()), plant)

  private lazy val migrated: ListMap[String, Vector[String]] =
    dumpOf(VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder()))

  "a copy of the prepared cluster" should {
    "equal a database migrated from empty, with content in every section expected to have it" in {
      CatalogDump.differences(migrated, copy()).values.toVector.sorted shouldBe empty
      migrated.collect { case (name, rows) if rows.isEmpty => name }.toSet shouldBe EmptySections
    }

    "be reported as different when a security setting, a sequence or the history differs" in {
      val planted = Seq(
        "policies"                   -> "DROP POLICY dashboards_select ON dashboards",
        "relations"                  -> "ALTER TABLE dashboards NO FORCE ROW LEVEL SECURITY",
        "relations"                  -> "REVOKE SELECT ON dashboards FROM helio_privileged",
        "roles"                      -> "ALTER ROLE helio_privileged NOBYPASSRLS",
        "role-and-database-settings" -> "ALTER ROLE helio_privileged SET statement_timeout = '1s'",
        "sequence-values"            -> "SELECT nextval((SELECT quote_ident(sequencename) FROM pg_sequences WHERE schemaname = 'public' ORDER BY 1 LIMIT 1))",
        "history"                    -> "UPDATE flyway_schema_history SET checksum = checksum + 1 WHERE installed_rank = 1"
      )
      planted.foreach { case (section, sql) =>
        withClue(s"planted: $sql\n") { CatalogDump.differences(migrated, copy(sql)).keySet should contain(section) }
      }
    }
  }
}
