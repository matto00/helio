package com.helio.testsupport

import com.helio.domain.model.{DashboardId, ShareToken, ShareTokenId, UserId}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.sharing.ShareTokenRepository
import slick.jdbc.PostgresProfile.api._

import java.nio.file.{Path, Paths}
import java.time.Instant
import scala.concurrent.ExecutionContext

/** HEL-2091: a deterministic panel-list world whose dropdown controls cover every outcome of the cardinality read, over the
 *  HEL-2081 NOBYPASSRLS harness (its users, callers, share token, statement log and golden comparator are inherited; its
 *  own goldens under `hel2081-panel-list-golden/` are never touched: this world writes to its own directory).
 *
 *  One dashboard, owned by A (B an `editor`, C a `viewer`), with these Outputs and dropdowns:
 *  - `OutRoot` (root node of pipeline PA, 51 rows): `team` 3 distinct (eligible), `many` 51 distinct (over the 50 cap:
 *    orphaned), `body` a `string-body` column (present, not Structured: orphaned, no read), `nulls` present with nothing but
 *    SQL NULL (count 0: eligible), a second dropdown on `team` (dedup inside one Output), and `fifty` exactly 50 distinct
 *    (the boundary: eligible).
 *  - a second panel on `OutRoot` with a `team` dropdown (the same key from another panel).
 *  - `OutStep` (a STEP node of PA, 51 rows): `team` 2 distinct, `many` 51 distinct (orphaned).
 *  - `OutEmpty` (root of pipeline PE, no snapshot rows): `team` present with no rows (count 0: eligible) and `ghost`
 *    (absent from the schema: orphaned, no read).
 *  - `OutB` (root of pipeline PB, created by B): `team` 2 distinct; removed for everyone once B's grant is revoked.
 *  The both-ids-NULL node (`node_step_id` and `root_id` both NULL) cannot be stored (`outputs_root_id_matches_node_step_id`,
 *  V98), so only the repository spec covers it. */
abstract class PanelListCardinalityWorld extends PanelListGoldenWorld {

  private def u(n: Int): String = f"00000000-0000-0000-0000-$n%012d"

  protected val CDash   = u(201)
  protected val CPipeA  = u(211)
  protected val CPipeB  = u(212)
  protected val CPipeE  = u(213)
  protected val CStep   = u(221)
  protected val COutRoot  = u(231)
  protected val COutStep  = u(232)
  protected val COutEmpty = u(233)
  protected val COutB     = u(234)
  protected val CPnRoot   = u(241)
  protected val CPnRoot2  = u(242)
  protected val CPnStep   = u(243)
  protected val CPnEmpty  = u(244)
  protected val CPnB      = u(245)
  protected val CShareId  = u(251)
  protected val CShareRaw = "hel2091-golden-share-token"

  override protected val GoldenDir: Path = Paths.get("src/test/resources/hel2091-dropdown-cardinality-golden")

  /** The ids of the Outputs B created: `removed` for every caller once B's `editor` grant is revoked. */
  protected val CRemovedWhenBRevoked: Seq[String] = Seq(COutB)

  private val Fixed      = "2026-03-04T05:06:07Z"
  private val Appearance = """{"background":"transparent","color":"inherit","transparency":0.0}"""
  private val DashAppearance = """{"background":"transparent","gridBackground":"transparent"}"""
  private val RootSchema =
    """[{"name":"team","type":"string"},{"name":"many","type":"string"},{"name":"body","type":"string-body"},{"name":"nulls","type":"string"},{"name":"fifty","type":"string"},{"name":"amount","type":"integer"}]"""
  private val StepSchema = """[{"name":"team","type":"string"},{"name":"many","type":"string"}]"""
  private val TeamSchema = """[{"name":"team","type":"string"}]"""

  private def ctl(id: String, column: String) = s"""{"id":"$id","kind":"dropdown","column":"$column","label":"L-$id"}"""

  private def pipeline(id: String, owner: String, lastRun: String): DBIOAction[Unit, NoStream, Effect.Write] = {
    val src = u(300 + id.takeRight(2).toInt)
    DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($src, ${s"src-$id"}, 'dataset', '{}', $owner::uuid, $Fixed::timestamptz, $Fixed::timestamptz)""",
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at, last_run_at, last_run_status)
             VALUES ($id, ${s"pipe-$id"}, $owner::uuid, $Fixed::timestamptz, $Fixed::timestamptz, $lastRun::timestamptz, 'succeeded')""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($id, $id, $src, 0)"""
    )
  }

  private def rootOutput(id: String, pipe: String, creator: String, schema: String): DBIO[Int] =
    sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, config, schema, root_id, created_at, updated_at)
           VALUES ($id, $pipe, NULL, $creator::uuid, ${s"out-$id"}, 'table', '{"compare":"previous_run"}'::jsonb, $schema::jsonb, $pipe,
                   $Fixed::timestamptz, $Fixed::timestamptz)"""

  private def panel(id: String, creator: String, createdAt: String, outputId: String, controls: String): DBIO[Int] =
    sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, output_controls, owner_id)
           VALUES ($id, $CDash, ${s"Panel $id"}, $creator, $createdAt::timestamptz, $createdAt::timestamptz, $Appearance, 'output', $outputId, $controls::jsonb, $creator::uuid)"""

  /** Truncate and seed (snapshot rows are inserted AFTER the truncate `seedGoldenWorld` and this method both rely on). */
  protected def seedCardinalityWorld(public: Boolean, bGrant: Boolean, cGrant: Boolean): Unit = {
    reset()
    await(superDb.run(sqlu"TRUNCATE node_snapshots"))
    await(superDb.run(DBIO.seq(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
             VALUES ($CDash, 'Cardinality', $userA, $Fixed::timestamptz, $Fixed::timestamptz, $DashAppearance::jsonb,
                     '{"lg":[],"md":[],"sm":[],"xs":[]}'::jsonb, $userA::uuid)""",
      pipeline(CPipeA, userA, "2026-01-02T03:04:05Z"),
      pipeline(CPipeB, userB, "2026-02-03T04:05:06Z"),
      pipeline(CPipeE, userA, "2026-01-03T03:04:05Z"),
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
             VALUES ($CStep, $CPipeA, 0, 'limit', '{"count":2000}', true, $Fixed::timestamptz, $Fixed::timestamptz, NULL, $CPipeA)""",
      rootOutput(COutRoot, CPipeA, userA, RootSchema),
      sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, config, schema, root_id, created_at, updated_at)
             VALUES ($COutStep, $CPipeA, $CStep, $userA::uuid, 'out-step', 'table', '{"compare":"previous_run"}'::jsonb, $StepSchema::jsonb, NULL,
                     $Fixed::timestamptz, $Fixed::timestamptz)""",
      rootOutput(COutEmpty, CPipeE, userA, TeamSchema),
      rootOutput(COutB, CPipeB, userB, TeamSchema),
      panel(CPnRoot, userA, "2026-03-04T05:06:01Z", COutRoot,
        Seq(ctl("team-ctl", "team"), ctl("many-ctl", "many"), ctl("body-ctl", "body"), ctl("nulls-ctl", "nulls"),
          ctl("team-dup-ctl", "team"), ctl("fifty-ctl", "fifty")).mkString("[", ",", "]")),
      panel(CPnRoot2, userA, "2026-03-04T05:06:02Z", COutRoot, "[" + ctl("team2-ctl", "team") + "]"),
      panel(CPnStep, userA, "2026-03-04T05:06:03Z", COutStep, Seq(ctl("s-team-ctl", "team"), ctl("s-many-ctl", "many")).mkString("[", ",", "]")),
      panel(CPnEmpty, userA, "2026-03-04T05:06:04Z", COutEmpty, Seq(ctl("e-team-ctl", "team"), ctl("e-ghost-ctl", "ghost")).mkString("[", ",", "]")),
      panel(CPnB, userB, "2026-03-04T05:06:05Z", COutB, "[" + ctl("b-team-ctl", "team") + "]")
    ).transactionally))
    // Root node of PA: 51 rows. `fifty` repeats its first value on the last row (50 distinct); `nulls` is JSON null throughout.
    await(superDb.run(
      sqlu"""INSERT INTO node_snapshots (pipeline_id, node_step_id, row_index, data, root_id)
             SELECT $CPipeA, NULL, i,
                    jsonb_build_object('team', 't' || (i % 3), 'many', 'm' || i, 'body', 'text ' || i,
                                       'nulls', NULL, 'fifty', 'f' || LEAST(i, 49), 'amount', i), $CPipeA
             FROM generate_series(0, 50) AS i"""
    ))
    // Step node of PA: 51 rows, `team` 2 distinct, `many` 51 distinct (root_id stays NULL for a step node).
    await(superDb.run(
      sqlu"""INSERT INTO node_snapshots (pipeline_id, node_step_id, row_index, data, root_id)
             SELECT $CPipeA, $CStep, i, jsonb_build_object('team', 's' || (i % 2), 'many', 'n' || i), NULL
             FROM generate_series(0, 50) AS i"""
    ))
    await(superDb.run(
      sqlu"""INSERT INTO node_snapshots (pipeline_id, node_step_id, row_index, data, root_id)
             SELECT $CPipeB, NULL, i, jsonb_build_object('team', 'b' || (i % 2)), $CPipeB FROM generate_series(0, 3) AS i"""
    ))
    if (bGrant) grant("dashboard", CDash, userB, "editor")
    if (cGrant) grant("dashboard", CDash, userC, "viewer")
    if (public) grantPublicViewer(CDash)
    await(new ShareTokenRepository(ctx)(ExecutionContext.global).insert(
      ShareToken(ShareTokenId(CShareId), DashboardId(CDash), UserId(userA), TokenHashing.sha256Hex(CShareRaw), None, None,
        Instant.parse(Fixed))
    ))
  }

  protected def cShareCaller: Caller.ShareLink = Caller.ShareLink(CShareRaw)
}
