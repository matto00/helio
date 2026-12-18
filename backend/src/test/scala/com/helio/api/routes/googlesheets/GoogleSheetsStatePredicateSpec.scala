package com.helio.api.routes.googlesheets

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.googlesheets.GoogleSheetsGrantStateRepository
import org.scalatest.BeforeAndAfterEach
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

/** HEL-492 change request 1: the user predicates in the state repository's SQL, proven on a database role that BYPASSES row
 *  level security (the superuser, as in dev and CI). Under the fixture's non-bypass app role the owner policy hides another
 *  user's row, so the other specs stay green even with these predicates deleted; here nothing but the SQL can keep the rows
 *  apart. */
class GoogleSheetsStatePredicateSpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture with BeforeAndAfterEach {

  override def beforeEach(): Unit = cleanDb()

  private lazy val bypassStates = new GoogleSheetsGrantStateRepository(bypassCtx)(typedSystem.executionContext)
  private val userA             = UserId(userIdA)
  private val userB             = UserId(userIdB)

  private def stateRowsOf(userId: String): Seq[String] =
    await(ctx.withSystemContext(sql"SELECT state FROM google_sheets_grant_states WHERE user_id = $userId::uuid ORDER BY state".as[String]))

  "The state repository on a role that bypasses RLS" should {

    "really bypass RLS (the premise of these tests)" in {
      await(bypassCtx.withUserContext(userIdA)(sql"SELECT rolsuper FROM pg_roles WHERE rolname = current_user".as[Boolean].head)) shouldBe true
      await(bypassStates.issue(userB))
      // User A's context still sees user B's row: no policy applies.
      await(bypassCtx.withUserContext(userIdA)(sql"SELECT count(*) FROM google_sheets_grant_states".as[Int].head)) shouldBe 1
    }

    "refuse to consume another user's state and leave that row in place" in {
      val issuedToB = await(bypassStates.issue(userB))
      await(bypassStates.consume(userA, issuedToB.state)) shouldBe None
      stateRowsOf(userIdB) shouldBe Seq(issuedToB.state)
      // Its owner still spends it, once.
      await(bypassStates.consume(userB, issuedToB.state)) shouldBe Some(issuedToB.codeVerifier)
      await(bypassStates.consume(userB, issuedToB.state)) shouldBe None
    }

    "prune only the issuing user's expired states" in {
      val bState = await(bypassStates.issue(userB))
      val aOld   = await(bypassStates.issue(userA))
      await(ctx.withSystemContext(sqlu"UPDATE google_sheets_grant_states SET expires_at = now() - interval '1 minute'"))
      val aNew = await(bypassStates.issue(userA))
      stateRowsOf(userIdB) shouldBe Seq(bState.state)
      stateRowsOf(userIdA) shouldBe Seq(aNew.state)
      stateRowsOf(userIdA) should not contain aOld.state
    }
  }
}
