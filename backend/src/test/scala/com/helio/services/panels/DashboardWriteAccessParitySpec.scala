package com.helio.services.panels

import com.helio.infrastructure.persistence.dashboards.{DashboardAccess, DashboardWriteAccess}
import com.helio.testsupport.DashboardGrantFixture
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.ExecutionContext

/** HEL-1898 D-1: the SQL function `helio_dashboard_write_access` and HEL-1889's Scala predicate
 *  `DashboardWriteAccess.currentAction` are two implementations of one rule. For each of the six states they must agree,
 *  whichever connection runs the function: the superuser, the privileged pool, and the NOBYPASSRLS app pool under an
 *  unrelated user's context (where a plain read cannot see the grant). The function is called through raw SQL. */
class DashboardWriteAccessParitySpec extends DashboardGrantFixture {

  private def viaFunction(run: String => String)(dashboard: String, user: String): DashboardAccess =
    run(s"SELECT helio_dashboard_write_access('$dashboard', '$user'::uuid)") match {
      case "owner"            => DashboardAccess.Owner
      case "editor"           => DashboardAccess.Editor
      case "viewer"           => DashboardAccess.Viewer
      case "no_access_public" => DashboardAccess.NoAccessPublic
      case "no_access"        => DashboardAccess.NoAccess
      case "gone"             => DashboardAccess.DashboardGone
      case other              => fail(s"unknown answer $other")
    }

  private def asSuper(q: String): String      = await(superDb.run(sql"#$q".as[String].head))
  private def asPrivileged(q: String): String = await(ctx.withSystemContext(sql"#$q".as[String].head))
  private def asAppUnder(user: String)(q: String): String = await(ctx.withUserContext(user)(sql"#$q".as[String].head))

  private def scalaPredicate(dashboard: String, user: String): DashboardAccess =
    await(ctx.withSystemContext(DashboardWriteAccess.currentAction(dashboard, user)(ExecutionContext.global)))

  "helio_dashboard_write_access" should {
    "agree with DashboardWriteAccess.currentAction for the six states, on every connection" in {
      val owned = seedDash()
      val editor = seedDash(); grantB(editor, "editor")
      val viewer = seedDash(); grantB(viewer, "viewer")
      val pub = seedDash(); grantPublic(pub)
      val nothing = seedDash()
      val gone = UUID.randomUUID().toString
      val states = Vector(
        (owned.dashboard, userA, DashboardAccess.Owner),
        (editor.dashboard, userB, DashboardAccess.Editor),
        (viewer.dashboard, userB, DashboardAccess.Viewer),
        (pub.dashboard, userB, DashboardAccess.NoAccessPublic),
        (nothing.dashboard, userB, DashboardAccess.NoAccess),
        (gone, userA, DashboardAccess.DashboardGone)
      )
      states.foreach { case (dashboard, user, expected) =>
        withClue(s"$expected: ") {
          scalaPredicate(dashboard, user) shouldBe expected
          viaFunction(asSuper)(dashboard, user) shouldBe expected
          viaFunction(asPrivileged)(dashboard, user) shouldBe expected
          // userC is unrelated to every dashboard: the app role cannot read the grants it is asked about.
          viaFunction(asAppUnder(userC))(dashboard, user) shouldBe expected
        }
      }
    }
  }
}
