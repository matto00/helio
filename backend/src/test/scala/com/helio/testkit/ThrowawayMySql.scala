package com.helio.testkit

import java.net.{InetAddress, ServerSocket}
import java.nio.file.{Files, Path, Paths}
import java.sql.{Connection, DriverManager}
import java.util.concurrent.TimeUnit
import scala.io.Source
import scala.util.{Try, Using}

/** HEL-2279 C1: a real MySQL or MariaDB server of this machine's own programs, for one spec: its data, socket and log under a
 *  directory the caller owns, on a free loopback port, stopped by its own process handle (also when the JVM ends). */
final class ThrowawayMySql private (process: Process, val port: Int, val flavour: String, hook: Thread) extends AutoCloseable {

  val user: String     = ThrowawayMySql.User
  val password: String = ThrowawayMySql.Password
  val database: String = ThrowawayMySql.Database

  def connection(): Connection =
    DriverManager.getConnection(s"jdbc:mysql://127.0.0.1:$port/$database?sslMode=PREFERRED", user, password)

  override def close(): Unit = {
    ThrowawayMySql.stop(process)
    Try(Runtime.getRuntime.removeShutdownHook(hook))
    ()
  }
}

object ThrowawayMySql {

  private val User     = "helio_spec"
  private val Password = "not-a-real-password"
  private val Database = "helio_spec"

  private val ServerPrograms = Vector("/usr/sbin/mysqld", "/usr/bin/mysqld", "/usr/sbin/mariadbd", "/usr/bin/mariadbd")
  private val MariaInstall   = Vector("/usr/bin/mariadb-install-db", "/usr/bin/mysql_install_db")

  private def executable(paths: Vector[String]): Option[String] = paths.find(p => Files.isExecutable(Paths.get(p)))

  def serverProgram: Option[String] = executable(ServerPrograms)

  private def run(command: Vector[String], log: Path): Int = {
    val process = new ProcessBuilder(command: _*).redirectErrorStream(true).redirectOutput(log.toFile).start()
    if (!process.waitFor(120, TimeUnit.SECONDS)) stop(process)
    process.waitFor()
  }

  private def stop(process: Process): Unit = {
    process.destroy()
    if (!process.waitFor(30, TimeUnit.SECONDS)) {
      process.destroyForcibly()
      process.waitFor(30, TimeUnit.SECONDS)
    }
    ()
  }

  private def tail(log: Path): String =
    Try(Using.resource(Source.fromFile(log.toFile, "ISO-8859-1"))(_.getLines().toVector.takeRight(30).mkString("\n"))).getOrElse("")

  /** `zone` is the server's own time zone (its `SYSTEM` zone). Throws when the server does not come up. */
  def start(directory: Path, zone: String): ThrowawayMySql = {
    val server  = serverProgram.getOrElse(sys.error("no mysqld or mariadbd program"))
    val version = directory.resolve("version.log")
    run(Vector(server, "--no-defaults", "--version"), version)
    val maria  = tail(version).contains("MariaDB")
    val data   = directory.resolve("data")
    val log    = directory.resolve("server.log")
    val asRoot = if (System.getProperty("user.name") == "root") Vector("--user=root") else Vector.empty
    val install =
      if (maria) {
        val program = executable(MariaInstall).getOrElse(sys.error("mariadbd without mariadb-install-db"))
        Vector(program, "--no-defaults", "--basedir=/usr", s"--datadir=$data", "--auth-root-authentication-method=normal", "--skip-test-db")
      } else Vector(server, "--no-defaults", "--initialize-insecure", s"--datadir=$data")
    if (run(install ++ asRoot, log) != 0) sys.error(s"initialising the data directory failed:\n${tail(log)}")

    val init = directory.resolve("init.sql")
    Files.writeString(init,
      s"""CREATE DATABASE $Database;
         |CREATE USER '$User'@'127.0.0.1' IDENTIFIED BY '$Password';
         |GRANT ALL PRIVILEGES ON $Database.* TO '$User'@'127.0.0.1';
         |""".stripMargin)
    val port    = Using.resource(new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")))(_.getLocalPort)
    val options = Vector(server, "--no-defaults", s"--datadir=$data", s"--port=$port", "--bind-address=127.0.0.1",
      s"--socket=${directory.resolve("s")}", s"--pid-file=${directory.resolve("pid")}", s"--init-file=$init", "--skip-name-resolve",
      "--innodb-buffer-pool-size=64M") ++ (if (maria) Vector.empty else Vector("--mysqlx=OFF")) ++ asRoot
    val builder = new ProcessBuilder(options: _*).redirectErrorStream(true).redirectOutput(log.toFile)
    builder.environment().put("TZ", zone)
    val process = builder.start()
    val hook    = new Thread(() => stop(process))
    Runtime.getRuntime.addShutdownHook(hook)
    val started = new ThrowawayMySql(process, port, if (maria) "MariaDB" else "MySQL", hook)
    val until   = System.nanoTime() + TimeUnit.SECONDS.toNanos(90)
    var up      = false
    while (!up && process.isAlive && System.nanoTime() < until) {
      up = Try(started.connection().close()).isSuccess
      if (!up) Thread.sleep(200)
    }
    if (!up) {
      started.close()
      sys.error(s"the server did not come up:\n${tail(log)}")
    }
    started
  }
}
