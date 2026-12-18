package com.helio.api.routes.googlesheets

import org.scalatest.BeforeAndAfterEach
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.sql.SQLException
import java.util.UUID

/** HEL-492 task 5.5: both new tables are owner-only under a NON-bypass role (the fixture's app role), with RLS enabled and
 *  forced and a WITH CHECK on writes. */
class GoogleSheetsRlsSpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture with BeforeAndAfterEach {

  override def beforeEach(): Unit = cleanDb()

  private val tables = Seq("google_sheets_grants", "google_sheets_grant_states")

  private def seedAsA(): Unit = {
    val refresh = UUID.randomUUID().toString
    await(ctx.withSystemContext(DBIO.seq(
      sqlu"""INSERT INTO connector_credentials (id, user_id, name, key_id, wrapped_data_key, nonce_dek, ciphertext, nonce_value)
             VALUES ($refresh::uuid, $userIdA::uuid, 'google-sheets:refresh', 'k', ''::bytea, ''::bytea, ''::bytea, ''::bytea)""",
      sqlu"""INSERT INTO google_sheets_grants (user_id, refresh_credential_id, scopes) VALUES ($userIdA::uuid, $refresh::uuid, 's')""",
      sqlu"""INSERT INTO google_sheets_grant_states (state, user_id, code_verifier, expires_at)
             VALUES ('state-of-a', $userIdA::uuid, 'v', now() + interval '5 minutes')"""
    )))
  }

  "The Google Sheets tables" should {

    "have RLS enabled and forced, with a USING and a WITH CHECK policy" in {
      for (t <- tables) {
        val flags = await(ctx.withSystemContext(
          sql"SELECT relrowsecurity, relforcerowsecurity FROM pg_class WHERE relname = $t".as[(Boolean, Boolean)]
        ))
        withClue(s"$t: ") { flags shouldBe Seq((true, true)) }
        val pol = await(ctx.withSystemContext(
          sql"SELECT (qual IS NOT NULL)::text, (with_check IS NOT NULL)::text FROM pg_policies WHERE tablename = $t".as[(String, String)]
        ))
        withClue(s"$t: ") { pol shouldBe Seq(("true", "true")) }
      }
    }

    "show user A's rows to A and hide them from B" in {
      seedAsA()
      await(ctx.withUserContext(userIdA)(sql"SELECT count(*) FROM google_sheets_grants".as[Int].head)) shouldBe 1
      await(ctx.withUserContext(userIdA)(sql"SELECT count(*) FROM google_sheets_grant_states".as[Int].head)) shouldBe 1
      await(ctx.withUserContext(userIdB)(sql"SELECT count(*) FROM google_sheets_grants".as[Int].head)) shouldBe 0
      await(ctx.withUserContext(userIdB)(sql"SELECT count(*) FROM google_sheets_grant_states".as[Int].head)) shouldBe 0
    }

    "let B neither update nor delete A's rows" in {
      seedAsA()
      await(ctx.withUserContext(userIdB)(sqlu"UPDATE google_sheets_grants SET scopes = 'hijacked'")) shouldBe 0
      await(ctx.withUserContext(userIdB)(sqlu"DELETE FROM google_sheets_grants")) shouldBe 0
      await(ctx.withUserContext(userIdB)(sqlu"DELETE FROM google_sheets_grant_states")) shouldBe 0
      grantsCount() shouldBe 1
      statesCount() shouldBe 1
    }

    "refuse B an insert that names A" in {
      seedAsA()
      val aRefresh = await(ctx.withSystemContext(sql"SELECT refresh_credential_id::text FROM google_sheets_grants".as[String].head))
      val g = the[SQLException] thrownBy await(ctx.withUserContext(userIdB)(
        sqlu"INSERT INTO google_sheets_grants (user_id, refresh_credential_id, scopes) VALUES ($userIdA::uuid, $aRefresh::uuid, 's')"
      ))
      g.getSQLState shouldBe "42501"
      val s = the[SQLException] thrownBy await(ctx.withUserContext(userIdB)(
        sqlu"""INSERT INTO google_sheets_grant_states (state, user_id, code_verifier, expires_at)
               VALUES ('forged', $userIdA::uuid, 'v', now() + interval '5 minutes')"""
      ))
      s.getSQLState shouldBe "42501"
    }
  }
}
