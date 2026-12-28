package com.helio.testkit

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.{Args, BeforeAndAfterAll, Reporter}
import org.scalatest.events.{Event, TestFailed, TestSucceeded}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.file.{Files, Path}
import java.security.MessageDigest
import java.sql.Connection
import scala.collection.mutable.ListBuffer
import scala.jdk.CollectionConverters._

/** HEL-2301: nothing one test class does to its server reaches the next one. Two real ScalaTest classes
 *  run one after the other, in both orders; each first looks for any mark and then leaves all of them. */
class PreparedClusterIsolationSpec extends AnyWordSpec with Matchers {

  private val Policies = Seq("dashboards_select" -> "dashboards", "panels_select" -> "panels")

  /** Each query counts one kind of mark, and reads 0 on a server nobody has touched. */
  private val marks: Seq[(String, String)] = Seq(
    "row"            -> "SELECT count(*) FROM users WHERE email LIKE 'hel2301-iso-%'",
    "table"          -> "SELECT count(*) FROM pg_tables WHERE tablename LIKE 'hel2301\\_iso\\_%'",
    "role"           -> "SELECT count(*) FROM pg_roles WHERE rolname LIKE 'hel2301\\_iso\\_%'",
    "role setting"   -> "SELECT count(*) FROM pg_db_role_setting WHERE setconfig::text LIKE '%hel2301%'",
    "server setting" -> "SELECT count(*) FROM pg_file_settings WHERE sourcefile LIKE '%postgresql.auto.conf'",
    "dropped policy" -> s"SELECT ${Policies.size} - count(*) FROM pg_policies WHERE policyname IN (${Policies.map(p => s"'${p._1}'").mkString(", ")})"
  )

  private def leaveMarks(connection: Connection, name: String, policy: (String, String)): Unit =
    Seq(
      s"INSERT INTO users (id, email, created_at) VALUES (gen_random_uuid(), 'hel2301-iso-$name@example.test', now())",
      s"CREATE TABLE hel2301_iso_$name (id int)",
      s"CREATE ROLE hel2301_iso_$name",
      s"ALTER ROLE helio_privileged SET application_name = 'hel2301-$name'",
      "ALTER SYSTEM SET work_mem = '7MB'",
      "SELECT pg_reload_conf()",
      s"DROP POLICY ${policy._1} ON ${policy._2}"
    ).foreach(sql => connection.createStatement().execute(sql))

  /** A test class like any other: its own start, its own close. It takes arguments, so sbt never runs it alone. */
  private final class Probe(name: String, policy: (String, String)) extends AnyWordSpec with Matchers with BeforeAndAfterAll {
    private var pg: EmbeddedPostgres = _
    override protected def beforeAll(): Unit = pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder())
    override protected def afterAll(): Unit  = if (pg != null) pg.close()

    "a test class" should {
      "find none of another class's marks, then leave its own" in {
        val connection = pg.getPostgresDatabase.getConnection
        try {
          val found = marks.map { case (kind, sql) =>
            val rs = connection.createStatement().executeQuery(sql)
            rs.next()
            kind -> rs.getInt(1)
          }
          found.filter(_._2 != 0) shouldBe empty
          leaveMarks(connection, name, policy)
        } finally connection.close()
      }
    }
  }

  private def runProbe(probe: Probe): Unit = {
    val events = ListBuffer.empty[Event]
    val status = probe.run(None, Args(new Reporter { def apply(e: Event): Unit = events.synchronized { events += e; () } }))
    val failures = events.collect { case f: TestFailed => f.message }
    withClue(s"${failures.mkString("\n")}\n") {
      failures shouldBe empty
      status.succeeds() shouldBe true
      events.count(_.isInstanceOf[TestSucceeded]) shouldBe 1
    }
  }

  private def contentHash(dir: Path): String = {
    val digest = MessageDigest.getInstance("SHA-256")
    val walk   = Files.walk(dir)
    try walk.iterator().asScala.filter(Files.isRegularFile(_)).toVector.sorted.foreach { file =>
      digest.update(dir.relativize(file).toString.getBytes)
      digest.update(Files.readAllBytes(file))
    } finally walk.close()
    digest.digest().map(b => f"$b%02x").mkString
  }

  "two test classes started one after the other" should {
    "see nothing of each other, in either order, and leave the prepared folder as it was" in {
      val prepared = PreparedCluster.shared.directory()
      val before   = contentHash(prepared)
      Seq(Seq("a", "b"), Seq("b", "a")).foreach { order =>
        order.foreach(name => runProbe(new Probe(name, Policies(if (name == "a") 0 else 1))))
      }
      contentHash(prepared) shouldBe before
    }
  }
}
