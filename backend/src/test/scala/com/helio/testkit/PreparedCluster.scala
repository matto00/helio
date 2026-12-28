package com.helio.testkit

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway

import java.nio.{ByteBuffer, ByteOrder}
import java.nio.file.{FileVisitResult, Files, Path, SimpleFileVisitor, StandardCopyOption}
import java.nio.file.attribute.BasicFileAttributes
import java.time.Duration

/** HEL-2301: a Postgres data folder that THIS process migrated and stopped cleanly once, which
 *  [[VerifiedEmbeddedPostgres.start]] copies for each test class.
 *
 *  It is built on first use, from this process's own classpath and Postgres binary, in its own new
 *  temporary folder, and deleted by a shutdown hook. Nothing is looked up on disk, so an old folder,
 *  another worktree's or another process's half-built one cannot be found at all.
 *
 *  A folder is published only after its migration finished AND its server is confirmed shut down
 *  cleanly; a failed build deletes it and the next caller builds again.
 *
 *  `migrate`, `stop` and `newDataDirectory` are test seams for planting build faults. */
final class PreparedCluster private[testkit] (
    migrate: EmbeddedPostgres => Unit,
    stop: EmbeddedPostgres => Path => Unit = pg => _ => pg.close(),
    newDataDirectory: () => Path = () => PreparedCluster.newDirectory(),
    atExit: (() => Unit) => Unit = run => { sys.addShutdownHook(run()); () }
) {

  private var built: Option[Path] = None

  /** The prepared folder, building it on the first successful call. Never write into it. */
  private[testkit] def directory(): Path = synchronized {
    built.getOrElse {
      val dir = build()
      built = Some(dir)
      dir
    }
  }

  private def build(): Path = {
    var dir: Path = null
    // Ownership-checked like every start: a port collision here must not migrate another cluster.
    val pg = VerifiedEmbeddedPostgres.startWith(
      EmbeddedPostgres.builder().setCleanDataDirectory(false),
      maxAttempts = 5,
      nextPort = () => 0,
      observeDataDirectory = VerifiedEmbeddedPostgres.showDataDirectory,
      // Registered before anything is written there: a process told to stop during the build leaves no data and no
      // server (an empty folder may remain).
      newDataDirectory = () => { dir = newDataDirectory(); deleteAtExit(dir); dir }
    )
    try {
      try migrate(pg)
      finally stop(pg)(dir)
      PreparedCluster.requireCleanShutdown(dir)
      dir
    } catch {
      case t: Throwable =>
        // zonky logs and swallows a failed stop, so the server may still run: stop it by its own
        // directory and delete the folder only once that is confirmed.
        VerifiedEmbeddedPostgres.cleanUpFailedStart(dir, Duration.ofSeconds(30), t)
        throw t
    }
  }

  /** Deletes `dir` when the process ends, stopping first any server that still runs on it (by its own
   *  directory); a folder whose server cannot be confirmed stopped is kept. */
  private def deleteAtExit(dir: Path): Unit =
    atExit { () =>
      VerifiedEmbeddedPostgres.cleanUpFailedStart(dir, Duration.ofSeconds(30), new IllegalStateException("the process ended"))
    }
}

object PreparedCluster {

  /** The one every default start copies: every migration on the test classpath, run the way the specs run it. */
  private[testkit] lazy val shared = new PreparedCluster(migrateFrom("classpath:db/migration"))

  private[testkit] def migrateFrom(location: String): EmbeddedPostgres => Unit = pg => {
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations(location).load().migrate()
    ()
  }

  private def newDirectory(): Path =
    Files.createTempDirectory("epgprep") // temp-dir-hygiene: reviewed — deleted by the shutdown hook, or at once when the build fails

  private val ControlStateOffset = 16
  private val ShutDown           = 1 // DBState.DB_SHUTDOWNED in pg_control

  /** Refuses a data folder whose server is running or did not shut down cleanly. An immediate stop also
   *  removes `postmaster.pid`, so the state recorded in `global/pg_control` is what catches it. */
  private[testkit] def requireCleanShutdown(dir: Path): Unit = {
    if (Files.exists(dir.resolve("postmaster.pid")))
      throw new IllegalStateException(s"Prepared cluster $dir still has a postmaster.pid; it must not be copied")
    val control = ByteBuffer.wrap(Files.readAllBytes(dir.resolve("global/pg_control"))).order(ByteOrder.LITTLE_ENDIAN)
    val state   = control.getInt(ControlStateOffset)
    if (state != ShutDown)
      throw new IllegalStateException(s"Prepared cluster $dir was not shut down cleanly (pg_control state $state); it must not be copied")
  }

  /** Files a server or zonky writes about one running instance; `cleanUpFailedStart` reads them. */
  private val PerInstance = Set("epg-lock", "postmaster.opts", "postmaster.pid")

  /** Copies the folder `from` into the existing empty folder `to`, keeping file permissions. */
  private[testkit] def copy(from: Path, to: Path): Unit = {
    Files.walkFileTree(from, new SimpleFileVisitor[Path] {
      override def preVisitDirectory(d: Path, attrs: BasicFileAttributes): FileVisitResult = {
        val target = to.resolve(from.relativize(d).toString)
        if (d != from) Files.createDirectory(target)
        Files.setPosixFilePermissions(target, Files.getPosixFilePermissions(d))
        FileVisitResult.CONTINUE
      }
      override def visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult = {
        val relative = from.relativize(file)
        if (!(relative.getNameCount == 1 && PerInstance.contains(relative.toString)))
          Files.copy(file, to.resolve(relative.toString), StandardCopyOption.COPY_ATTRIBUTES)
        FileVisitResult.CONTINUE
      }
    })
    ()
  }
}
