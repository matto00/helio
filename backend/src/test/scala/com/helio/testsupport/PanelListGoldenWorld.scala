package com.helio.testsupport

import com.helio.domain.model.{DashboardId, ShareToken, ShareTokenId, UserId}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.sharing.ShareTokenRepository
import slick.jdbc.PostgresProfile.api._

import java.nio.file.{Files, Path, Paths}
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import scala.concurrent.ExecutionContext

/** HEL-2081: a fully deterministic panel-list world (fixed ids, fixed timestamps) over the NOBYPASSRLS harness, and the
 *  golden-file comparator that proves `GET /api/dashboards/:id/panels` bodies are byte-identical for every caller.
 *
 *  Everything a body carries is fixed by this file: ids, times, the dashboard's stored layout and `canvas` background,
 *  each pipeline's `last_run_at` (so `dataAsOf` is non-null on the live panels bound to a pipeline with a run), a dropdown
 *  on an orphaned column (`orphanedControlIds` non-empty) and a text panel.
 *  Users: A owns the dashboard and pipeline PA, B created the Outputs on pipeline PB (an `editor` grantee), C is a `viewer`.
 *  Nothing is normalised: a non-deterministic field is a seed bug to fix here, never a body to massage. */
abstract class PanelListGoldenWorld extends PanelOutputStandingFixture {

  protected val appCount  = new AtomicInteger(0)
  protected val privCount = new AtomicInteger(0)
  protected val stmtLog   = new StatementLog

  /** Count and log every statement the two route pools run (the superuser pool seeds and is never counted). */
  override protected def wrapPool(role: Option[String], ds: DataSource): DataSource = role match {
    case Some("helio_app_test")   => CountingDataSource.wrap(ds, appCount, stmtLog, "app")
    case Some("helio_privileged") => CountingDataSource.wrap(ds, privCount, stmtLog, "priv")
    case _                        => ds
  }

  private def uid(n: Int): String = f"00000000-0000-0000-0000-$n%012d"

  protected val Dash       = uid(1)
  protected val PipeA      = uid(11)  // owned by A, has a recorded last run
  protected val PipeB      = uid(12)  // owned by B, has a (different) recorded last run
  protected val PipeNoRun  = uid(13)  // owned by A, never ran: dataAsOf null on a LIVE panel
  protected val OutTableB  = uid(21)
  protected val OutMetricB = uid(22)
  protected val OutInsightB = uid(23)
  protected val OutOwnA    = uid(24)
  protected val OutNoRunA  = uid(25)
  protected val PnTableB   = uid(31)  // B's table: dropdown on `team` (in the schema) and on `ghost` (orphaned)
  protected val PnMetricB  = uid(32)
  protected val PnInsightB = uid(33)
  protected val PnOwnA     = uid(34)
  protected val PnNoRunA   = uid(35)
  // No unbound Output panel: `panels_output_kind_requires_output_id` (V94) forbids `kind = 'output'` with a NULL `output_id`,
  // so the resolver's `outputId = None` branch cannot be reached from stored data (design D6 asked for one; it cannot exist).
  protected val PnText     = uid(37)
  protected val ShareTokenId1 = uid(41)
  protected val ShareRaw   = "hel2081-golden-share-token"

  /** Output ids bound to B's pipeline: removed for every caller once B's dashboard grant is revoked. */
  protected val RemovedWhenBRevoked: Seq[String] = Seq(OutTableB, OutMetricB, OutInsightB)

  private val Fixed   = "2026-03-04T05:06:07Z"
  private val Appearance = """{"background":"transparent","color":"inherit","transparency":0.0}"""
  private val Schema =
    """[{"name":"region","type":"string"},{"name":"team","type":"string"},{"name":"amount","type":"integer"}]"""
  private val Controls =
    """[{"id":"team-ctl","kind":"dropdown","column":"team","label":"Team"},{"id":"ghost-ctl","kind":"dropdown","column":"ghost","label":"Ghost"}]"""
  private val DashAppearance =
    """{"background":"transparent","gridBackground":"transparent","canvas":{"kind":"gradient","direction":"to-bottom-right","stops":["#9ca3af","#a1a1aa"]}}"""

  private def layoutJson: String = {
    def item(id: String, x: Int, y: Int) = s"""{"panelId":"$id","x":$x,"y":$y,"w":4,"h":3}"""
    val ids = Seq(PnTableB, PnMetricB, PnInsightB, PnOwnA, PnNoRunA, PnText, uid(99)) // uid(99): a stale id
    val lg  = ids.zipWithIndex.map { case (id, i) => item(id, (i % 3) * 4, (i / 3) * 3) }.mkString("[", ",", "]")
    s"""{"lg":$lg,"md":${lg.replace("\"w\":4", "\"w\":6")},"sm":[],"xs":[]}"""
  }

  private def pipeline(id: String, owner: String, lastRun: Option[String]): DBIOAction[Unit, NoStream, Effect.Write] = {
    val src  = uid(60 + id.takeRight(2).toInt)
    val last = lastRun.orNull
    DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($src, ${s"src-$id"}, 'dataset', '{}', $owner::uuid, $Fixed::timestamptz, $Fixed::timestamptz)""",
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at, last_run_at, last_run_status)
             VALUES ($id, ${s"pipe-$id"}, $owner::uuid, $Fixed::timestamptz, $Fixed::timestamptz, $last::timestamptz, 'succeeded')""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($id, $id, $src, 0)"""
    )
  }

  private def output(id: String, pipe: String, creator: String, kind: String): DBIO[Int] =
    sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, config, schema, root_id, created_at, updated_at)
           VALUES ($id, $pipe, NULL, $creator::uuid, ${s"out-$id"}, $kind, '{"compare":"previous_run"}'::jsonb, $Schema::jsonb, $pipe,
                   $Fixed::timestamptz, $Fixed::timestamptz)"""

  private def panel(id: String, creator: String, createdAt: String, kind: String, outputId: Option[String], controls: String): DBIO[Int] = {
    val oid = outputId.orNull
    sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, output_controls, owner_id)
           VALUES ($id, $Dash, ${s"Panel $id"}, $creator, $createdAt::timestamptz, $createdAt::timestamptz, $Appearance, $kind, $oid, $controls::jsonb, $creator::uuid)"""
  }

  /** Truncate and seed the one dashboard. `public` adds the public viewer grant; `bGrant` keeps B's `editor` grant
   *  (revoking it is the HEL-1863 revoked-creator case: B's Outputs go removed); `cGrant` keeps C's `viewer` grant. */
  protected def seedGoldenWorld(public: Boolean, bGrant: Boolean, cGrant: Boolean): Unit = {
    reset()
    await(superDb.run(sqlu"TRUNCATE node_snapshots"))
    await(superDb.run(DBIO.seq(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
             VALUES ($Dash, 'Golden', $userA, $Fixed::timestamptz, $Fixed::timestamptz, $DashAppearance::jsonb, $layoutJson::jsonb, $userA::uuid)""",
      pipeline(PipeA, userA, Some("2026-01-02T03:04:05Z")),
      pipeline(PipeB, userB, Some("2026-02-03T04:05:06Z")),
      pipeline(PipeNoRun, userA, None),
      output(OutTableB, PipeB, userB, "table"),
      output(OutMetricB, PipeB, userB, "metric"),
      output(OutInsightB, PipeB, userB, "insight"),
      output(OutOwnA, PipeA, userA, "table"),
      output(OutNoRunA, PipeNoRun, userA, "chart"),
      panel(PnTableB, userB, "2026-03-04T05:06:01Z", "output", Some(OutTableB), Controls),
      panel(PnMetricB, userB, "2026-03-04T05:06:02Z", "output", Some(OutMetricB), "[]"),
      panel(PnInsightB, userB, "2026-03-04T05:06:03Z", "output", Some(OutInsightB), "[]"),
      panel(PnOwnA, userA, "2026-03-04T05:06:04Z", "output", Some(OutOwnA), Controls),
      panel(PnNoRunA, userA, "2026-03-04T05:06:05Z", "output", Some(OutNoRunA), "[]"),
      panel(PnText, userA, "2026-03-04T05:06:07Z", "text", None, "[]")
    ).transactionally))
    seedRows(PipeB, Seq(("East", "a", 1), ("West", "b", 2)))
    seedRows(PipeA, Seq(("East", "a", 1), ("West", "b", 2)))
    if (bGrant) grant("dashboard", Dash, userB, "editor")
    if (cGrant) grant("dashboard", Dash, userC, "viewer")
    if (public) grantPublicViewer(Dash)
    await(new ShareTokenRepository(ctx)(ExecutionContext.global).insert(
      ShareToken(ShareTokenId(ShareTokenId1), DashboardId(Dash), UserId(userA), TokenHashing.sha256Hex(ShareRaw), None, None,
        Instant.parse(Fixed))
    ))
  }

  protected def shareCaller: Caller.ShareLink = Caller.ShareLink(ShareRaw)

  // ---- golden files --------------------------------------------------------------------------------------------------

  protected val GoldenDir: Path = Paths.get("src/test/resources/hel2081-panel-list-golden")

  protected val generated = new ConcurrentLinkedQueue[String]()

  /** The status line then the exact body bytes. A missing golden is written (so the files can be captured from the
   *  resolver as it stands), recorded in `generated`, and the final test of the spec FAILS on a non-empty `generated`,
   *  so a deleted golden can never pass silently. */
  protected def assertGolden(name: String, status: Int, body: String): Unit = {
    val file     = GoldenDir.resolve(s"$name.golden")
    val actual   = s"$status\n$body"
    if (!Files.exists(file)) {
      Files.createDirectories(GoldenDir)
      Files.writeString(file, actual)
      generated.add(name)
    }
    val expected = Files.readString(file)
    withClue(s"golden $name: ")(actual shouldBe expected)
  }
}
