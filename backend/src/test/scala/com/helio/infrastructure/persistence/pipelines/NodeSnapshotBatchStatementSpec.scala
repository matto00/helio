package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.panels.LockRaceSupport
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json._

import scala.concurrent.Await
import scala.concurrent.duration._
import scala.util.Try

/** HEL-2272 D4: the snapshot write sends ONE insert statement per batch, and what it stores is what one insert per row
 *  stored: the same `jsonb` per `row_index`, for text that a Postgres array literal has to quote and escape. */
class NodeSnapshotBatchStatementSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with LockRaceSupport {

  private val owner                        = newId()
  private var appDb: JdbcBackend.Database  = _
  private var privDb: JdbcBackend.Database = _
  private var repo: NodeSnapshotRepository = _

  override def beforeAll(): Unit = {
    startPostgres()
    flyway(None).migrate()
    val su = superConn()
    try {
      seedUser(su, owner)
      exec(su, "CREATE TABLE hel2272_statements (n serial)")
      exec(su, "GRANT INSERT ON hel2272_statements TO helio_privileged")
      exec(su, "GRANT USAGE ON SEQUENCE hel2272_statements_n_seq TO helio_privileged")
      exec(su, """CREATE FUNCTION hel2272_count() RETURNS trigger LANGUAGE plpgsql AS $$
                 |BEGIN INSERT INTO hel2272_statements DEFAULT VALUES; RETURN NULL; END $$""".stripMargin)
      exec(su, "CREATE TRIGGER hel2272_count AFTER INSERT ON node_snapshots FOR EACH STATEMENT EXECUTE FUNCTION hel2272_count()")
    } finally su.close()
    appDb  = racePool(None)
    privDb = racePool(Some("SET ROLE helio_privileged"))
    repo   = new NodeSnapshotRepository(raceDbContext(appDb, privDb))
  }

  override def afterAll(): Unit = {
    Try(appDb.close()); Try(privDb.close()); pg.close(); super.afterAll()
  }

  private val Awkward: Vector[String] = Vector(
    "", "NULL", "null", "a,b", "{}", "{a,b}", "\"quoted\"", "back\\slash", "\\\"", "line\nbreak\r\ttab", "'single'", "ж 漢 🜨", " padded ", "\u0001\u001f", "\uFFFF"
  )

  private def awkwardRows(n: Int): Vector[JsObject] =
    Vector.tabulate(n)(i => JsObject("i" -> JsNumber(i), Awkward(i % Awkward.size) + "k" -> JsString(Awkward(i % Awkward.size)),
      "nested" -> JsArray(JsString(Awkward((i + 3) % Awkward.size)), JsNull, JsBoolean(true), JsNumber(BigDecimal("1234567890.000000001")))))

  private def statements(): Int = {
    val su = superConn()
    try rows(su, "SELECT count(*) FROM hel2272_statements")(_.getInt(1)).head finally su.close()
  }

  /** `(row_index, stored jsonb as text)` of one node. */
  private def stored(where: String): Vector[(Int, String)] = {
    val su = superConn()
    try rows(su, s"SELECT row_index, data::text FROM node_snapshots WHERE $where ORDER BY row_index")(r => (r.getInt(1), r.getString(2)))
    finally su.close()
  }

  /** What one single-row `::jsonb` insert per row would have stored, read back the same way. */
  private def expected(written: Vector[JsObject]): Vector[(Int, String)] = {
    val su = superConn()
    try {
      val st = su.prepareStatement("SELECT (?::jsonb)::text")
      try written.zipWithIndex.map { case (row, i) =>
        st.setString(1, row.compactPrint)
        val rs = st.executeQuery(); rs.next(); (i, rs.getString(1))
      } finally st.close()
    } finally su.close()
  }

  "the snapshot write" should {
    Seq("step-bound", "root-bound").foreach { kind =>
      s"send one statement per batch and store every $kind row unchanged, special characters included" in {
        val fx = seedTwoRootPipeline(owner)
        val step = if (kind == "step-bound") Some(seedRootStep(fx.pipelineId, fx.root1)) else None
        val root = if (step.isDefined) None else Some(fx.root1)
        val written = awkwardRows(450)
        val before  = statements()
        Await.result(repo.overwriteRows(fx.pipelineId, step, written, root), 30.seconds)
        statements() - before shouldBe repo.batchesOf(written, repo.SnapshotBatchMaxChars).size
        statements() - before shouldBe 3
        val where = step.fold(s"root_id = '${fx.root1}' AND node_step_id IS NULL")(s => s"node_step_id = '$s' AND root_id IS NULL")
        stored(s"pipeline_id = '${fx.pipelineId}' AND $where") shouldBe expected(written)
      }
    }
  }
}
