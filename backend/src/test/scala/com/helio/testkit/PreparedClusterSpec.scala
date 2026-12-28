package com.helio.testkit

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.IOException
import java.nio.file.{Files, Path, Paths}
import java.sql.SQLException
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.{AtomicBoolean, AtomicReference}
import scala.concurrent.{Await, Future}
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration._

/** HEL-2301: planted faults in building the prepared cluster, and the deletion of a class's copy. */
class PreparedClusterSpec extends AnyWordSpec with Matchers with TempDirectorySupport {

  private def migrationsIn(files: (String, String)*): String = {
    val dir = newTempDir("hel2301-migrations")
    files.foreach { case (name, sql) => Files.writeString(dir.resolve(name), sql) }
    s"filesystem:$dir"
  }

  private lazy val good = PreparedCluster.migrateFrom(migrationsIn("V1__a.sql" -> "CREATE TABLE a (id int);"))

  /** Remembers the folder of the latest build, to see what a failed one leaves behind. */
  private class Observed {
    val last = new AtomicReference[Path]()
    val next: () => Path = () => {
      val dir = Files.createTempDirectory("hel2301-build") // temp-dir-hygiene: reviewed — deleted by the failed build or the shutdown hook
      last.set(dir)
      dir
    }
  }

  private def copyOf(prepared: PreparedCluster, afterStart: EmbeddedPostgres => Unit = _ => ()): EmbeddedPostgres =
    VerifiedEmbeddedPostgres.startWith(
      EmbeddedPostgres.builder(),
      maxAttempts = 1,
      nextPort = () => 0,
      observeDataDirectory = VerifiedEmbeddedPostgres.showDataDirectory,
      afterLibraryStart = afterStart,
      postLaunchWait = Duration.ofSeconds(10),
      prepared = Some(prepared)
    )

  private def strings(pg: EmbeddedPostgres, sql: String): Vector[String] = {
    val connection = pg.getPostgresDatabase.getConnection
    try {
      val rs = connection.createStatement().executeQuery(sql)
      Iterator.continually(rs).takeWhile(_.next()).map(_.getString(1)).toVector
    } finally connection.close()
  }

  "building the prepared cluster" should {
    "fail the request when a migration fails half-way, publish nothing and build again next time" in {
      val broken = PreparedCluster.migrateFrom(
        migrationsIn("V1__a.sql" -> "CREATE TABLE a (id int);", "V2__b.sql" -> "CREATE TABLE nonsense (")
      )
      val fail     = new AtomicBoolean(true)
      val observed = new Observed
      val prepared = new PreparedCluster(pg => if (fail.get) broken(pg) else good(pg), newDataDirectory = observed.next)

      val error = the[Exception] thrownBy prepared.directory()
      error.getMessage should include("V2__b.sql")
      Files.exists(observed.last.get) shouldBe false

      fail.set(false)
      prepared.directory() shouldBe observed.last.get
    }

    "refuse a folder whose server is still running, and stop that server" in {
      val observed = new Observed
      val running  = new AtomicReference[EmbeddedPostgres]()
      val prepared = new PreparedCluster(good, stop = pg => _ => running.set(pg), newDataDirectory = observed.next)
      val error    = the[IllegalStateException] thrownBy prepared.directory()
      error.getMessage should include("postmaster.pid")
      a[SQLException] should be thrownBy strings(running.get, "SELECT 1")
      Files.exists(observed.last.get) shouldBe false
    }

    "refuse a folder whose server was stopped without a clean shutdown" in {
      val observed  = new Observed
      val pidAtStop = new AtomicBoolean(true)
      val prepared = new PreparedCluster(
        good,
        stop = _ => dir => {
          VerifiedEmbeddedPostgres.stopByDirectory(dir, dir.resolve("postmaster.opts"), () => ()) shouldBe None
          pidAtStop.set(Files.exists(dir.resolve("postmaster.pid")))
        },
        newDataDirectory = observed.next
      )
      val error = the[IllegalStateException] thrownBy prepared.directory()
      pidAtStop.get shouldBe false // so the pg_control state, not the pid file, is what refused it
      error.getMessage should include("not shut down cleanly")
      Files.exists(observed.last.get) shouldBe false
    }

    "stop its server and delete its folder when the process is told to stop during the build" in {
      val observed    = new Observed
      val exitActions = new ConcurrentLinkedQueue[() => Unit]()
      val running     = new AtomicReference[EmbeddedPostgres]()
      val leftAtExit  = new AtomicBoolean(true)
      val prepared = new PreparedCluster(
        pg => {
          good(pg)
          running.set(pg)
          exitActions.forEach(action => action()) // what the shutdown hooks would run at this moment
          leftAtExit.set(Files.exists(observed.last.get))
        },
        newDataDirectory = observed.next,
        atExit = action => { exitActions.add(action); () }
      )
      an[IOException] should be thrownBy prepared.directory()
      leftAtExit.get shouldBe false
      a[SQLException] should be thrownBy strings(running.get, "SELECT 1")
    }

    "keep two builds with different migrations apart when they run at once" in {
      val left  = new PreparedCluster(PreparedCluster.migrateFrom(migrationsIn("V1__left.sql" -> "CREATE TABLE l (id int);")))
      val right = new PreparedCluster(PreparedCluster.migrateFrom(migrationsIn("V1__right.sql" -> "CREATE TABLE r (id int);")))
      Await.result(Future.sequence(Seq(left, right).map(p => Future(p.directory()))), 2.minutes)
      Seq(left -> "V1__left.sql", right -> "V1__right.sql").foreach { case (prepared, script) =>
        val pg = copyOf(prepared)
        try strings(pg, "SELECT script FROM flyway_schema_history") shouldBe Vector(script)
        finally pg.close()
      }
    }
  }

  "a class's copy" should {
    "be copied again on another port when the first port belongs to another cluster" in {
      val prepared = new PreparedCluster(good)
      val holder   = copyOf(prepared)
      try {
        val own = VerifiedEmbeddedPostgres.startWith(
          EmbeddedPostgres.builder().setPort(holder.getPort),
          maxAttempts = 2,
          nextPort = () => 0,
          observeDataDirectory = VerifiedEmbeddedPostgres.showDataDirectory,
          prepared = Some(prepared)
        )
        try {
          own.getPort should not be holder.getPort
          strings(own, "SELECT script FROM flyway_schema_history") shouldBe Vector("V1__a.sql")
        } finally own.close()
      } finally holder.close()
    }

    "be deleted when the class closes its server, and when the start fails after the copy" in {
      val prepared = new PreparedCluster(good)
      val pg       = copyOf(prepared)
      val dir      = Paths.get(VerifiedEmbeddedPostgres.showDataDirectory(pg))
      Files.exists(dir) shouldBe true
      pg.close()
      Files.exists(dir) shouldBe false

      val failedDir = new AtomicReference[Path]()
      val injected  = new IOException("hel2301 injected")
      val thrown = the[IOException] thrownBy copyOf(
        prepared,
        afterStart = started => { failedDir.set(Paths.get(VerifiedEmbeddedPostgres.showDataDirectory(started))); throw injected }
      )
      (thrown should be).theSameInstanceAs(injected)
      Files.exists(failedDir.get) shouldBe false
    }
  }
}
