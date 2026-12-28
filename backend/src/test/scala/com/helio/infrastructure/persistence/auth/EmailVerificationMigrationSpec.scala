package com.helio.infrastructure.persistence.auth

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.UUID

/** HEL-1715: the migration keeps every existing tier, leaves password accounts unverified and marks Google accounts verified. */
class EmailVerificationMigrationSpec extends AnyWordSpec with Matchers {

  "The email-verification migration" should {
    "leave an existing beta password account unverified and mark a Google account verified, changing no tier" in {
      val pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
      try {
        val url = pg.getJdbcUrl("postgres", "postgres")
        def flyway(target: Option[String]) = {
          val c = Flyway.configure().dataSource(url, "postgres", "postgres").locations("classpath:db/migration")
          target.foreach(c.target)
          c.load()
        }
        flyway(Some("158")).migrate()
        val conn = pg.getPostgresDatabase.getConnection
        val pw   = UUID.randomUUID(); val g = UUID.randomUUID()
        try {
          val st = conn.createStatement()
          st.execute(s"INSERT INTO users (id, email, created_at, tier, password_hash) VALUES ('$pw', 'old-pw@helio.test', now(), 'beta', 'x')")
          st.execute(s"INSERT INTO users (id, email, created_at, tier, google_id) VALUES ('$g', 'old-g@helio.test', now(), 'free', 'sub-1')")
          flyway(None).migrate()
          def row(id: UUID) = {
            val rs = st.executeQuery(s"SELECT tier, email_verified_at IS NOT NULL FROM users WHERE id = '$id'")
            rs.next(); (rs.getString(1), rs.getBoolean(2))
          }
          row(pw) shouldBe (("beta", false))
          row(g) shouldBe (("free", true))
          st.close()
        } finally conn.close()
      } finally pg.close()
    }
  }
}
