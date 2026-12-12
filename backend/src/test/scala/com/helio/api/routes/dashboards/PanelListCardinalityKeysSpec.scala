package com.helio.api.routes.dashboards

import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{CardinalityKey, NodeSnapshotRepository, OutputRepository}
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.OutputHistoryApiHarness
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

/** HEL-2091 (standing constraint C1): which keys the ONE batched cardinality read of a panel-list request carries, asserted
 *  on the keys themselves, never on SQL text (the batch binds every id, so its text names none). A recording
 *  `NodeSnapshotRepository` subclass sees the actual `distinctValueCountsCapped(keys, cap)` call and any per-control
 *  `distinctValueCountCapped` call. The dashboard has two live Outputs with `team` dropdowns (one with a repeated dropdown, a
 *  dropdown on an absent column and one on a non-Structured column) and one panel whose Output the standing statement
 *  reports NOT live (removed): its key must never be asked for. */
class PanelListCardinalityKeysSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with BeforeAndAfterAll
    with OutputHistoryApiHarness {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  override protected def harnessEc: ExecutionContext     = typedSystem.executionContext

  private var ownerId: String = _
  override def beforeAll(): Unit = { super.beforeAll(); startHarness(); ownerId = seedUser() }
  override def afterAll(): Unit  = { stopHarness(); super.afterAll() }

  private final case class Seeded(dash: String, pipeLive1: String, pipeLive2: String, outRemoved: String, pipeRemoved: String)

  private def ctl(id: String, column: String) = s"""{"id":"$id","kind":"dropdown","column":"$column","label":"L"}"""

  private def seedPanel(dash: String, outputId: String, controls: String): Unit =
    awaitDb(db.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, output_controls, owner_id)
             VALUES (${UUID.randomUUID().toString}, $dash, 'P', $ownerId, now(), now(),
                     '{"background":"transparent","color":"inherit","transparency":0.0}',
                     'output', $outputId, $controls::jsonb, ${ownerId}::uuid)"""
    ))

  private def seed(): Seeded = {
    val dash = UUID.randomUUID().toString
    awaitDb(db.run(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
             VALUES ($dash, 'Dash', $ownerId, now(), now(), '{"background":"transparent","gridBackground":"transparent"}',
                     '{"lg":[],"md":[],"sm":[],"xs":[]}', ${ownerId}::uuid)"""
    ))
    val schema = """[{"name":"team","type":"string"},{"name":"body","type":"string-body"}]"""
    def output(): (String, String) = {
      val (pid, oid) = seedPipelineWithOutput(ownerId, "table")
      awaitDb(db.run(sqlu"UPDATE outputs SET schema = $schema::jsonb WHERE id = $oid"))
      (pid, oid)
    }
    val (p1, o1) = output(); val (p2, o2) = output(); val (p3, o3) = output()
    seedPanel(dash, o1, Seq(ctl("a", "team"), ctl("b", "team"), ctl("c", "ghost"), ctl("d", "body")).mkString("[", ",", "]"))
    seedPanel(dash, o2, "[" + ctl("e", "team") + "]")
    seedPanel(dash, o3, "[" + ctl("f", "team") + "]")
    Seeded(dash, p1, p2, o3, p3)
  }

  private final class Recording(c: DbContext) extends NodeSnapshotRepository(c) {
    val batches = new ConcurrentLinkedQueue[(Vector[CardinalityKey], Int)]()
    val singles = new ConcurrentLinkedQueue[String]()
    override def distinctValueCountsCapped(keys: Vector[CardinalityKey], capPlusOne: Int): Future[Map[CardinalityKey, Int]] = {
      batches.add((keys, capPlusOne)); super.distinctValueCountsCapped(keys, capPlusOne)
    }
    override def distinctValueCountCapped(p: String, s: Option[String], r: Option[String], column: String, cap: Int): Future[Int] = {
      singles.add(column); super.distinctValueCountCapped(p, s, r, column, cap)
    }
  }

  "the panel-list read of a dashboard with live and removed dropdown panels" should {
    "ask for exactly the keys of the live present-column dropdowns, once, with the cap, and never for a removed panel" in {
      val s         = seed()
      val recording = new Recording(ctx)
      val repo = new OutputRepository(ctx)(harnessEc) {
        // the standing statement says the third Output is not live: its panel is `removed`
        override def liveOutputKinds(dashboardId: DashboardId, outputIds: Iterable[String]) =
          super.liveOutputKinds(dashboardId, outputIds).map(_.filter { case (id, _) => id != s.outRemoved })(harnessEc)
      }
      val resolver = new PublicPanelListResolver(
        panelRepo, Some(AuthenticatedUser(UserId(ownerId))), repo, Some(pipelineRepo), Some(recording), Some(dashboardRepo)
      )(harnessEc)
      val page = Await.result(resolver.panelList(s.dash, Page(0, 100), ResourceAccess.Owner), 30.seconds)
      page.items should have size 3

      recording.singles.asScala.toVector shouldBe Vector.empty
      val batches = recording.batches.asScala.toVector
      batches should have size 1
      val (keys, cap) = batches.head
      cap shouldBe 51
      // D7.5: the key set of the live present-column dropdowns (two panels' `team`; `ghost` is absent and `body` is not
      // Structured, so neither needs a count); the repeated `team` dropdown repeats its key, which the repository de-duplicates
      keys.toSet shouldBe Set(
        CardinalityKey(s.pipeLive1, None, Some(s.pipeLive1), "team"),
        CardinalityKey(s.pipeLive2, None, Some(s.pipeLive2), "team")
      )
      // D7.4: the removed panel's pipeline is in no key
      keys.map(_.pipelineId) should not contain s.pipeRemoved
    }

    "ask for nothing at all when no dropdown needs a count" in {
      val dash = UUID.randomUUID().toString
      awaitDb(db.run(
        sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
               VALUES ($dash, 'Dash', $ownerId, now(), now(), '{"background":"transparent","gridBackground":"transparent"}',
                       '{"lg":[],"md":[],"sm":[],"xs":[]}', ${ownerId}::uuid)"""
      ))
      val (_, oid) = seedPipelineWithOutput(ownerId, "table")
      seedPanel(dash, oid, "[" + ctl("g", "ghost") + "]") // empty schema: absent column, orphaned with no read
      val recording = new Recording(ctx)
      val resolver = new PublicPanelListResolver(
        panelRepo, Some(AuthenticatedUser(UserId(ownerId))), outputRepo, Some(pipelineRepo), Some(recording), Some(dashboardRepo)
      )(harnessEc)
      Await.result(resolver.panelList(dash, Page(0, 100), ResourceAccess.Owner), 30.seconds).items should have size 1
      recording.batches.asScala.toVector shouldBe Vector.empty
      recording.singles.asScala.toVector shouldBe Vector.empty
    }
  }
}
