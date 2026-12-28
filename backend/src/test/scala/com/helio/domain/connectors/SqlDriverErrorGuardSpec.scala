package com.helio.domain.connectors

import com.helio.domain.model.SqlSourceConfig
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.SqlTestTls
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.nio.file.{Files, Paths}
import java.sql.{Connection, SQLException}
import scala.util.{Success, Try, Using}

/** HEL-2256: what the driver-error handling must leave alone: runtime failures, an open connection, and every login that worked. */
class SqlDriverErrorGuardSpec extends AnyWordSpec with Matchers {

  private def connect(config: SqlSourceConfig): Connection =
    SqlConnectorDriver.connect(config, _ => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)

  private def postgresql(port: Int, user: String, password: String): SqlSourceConfig =
    SqlTestTls.insecure(SqlSourceConfig("postgresql", "db.logins.invalid", port, "postgres", user, password, "SELECT 1"))

  private def currentUser(connection: Connection): String =
    Using.resource(connection) { c =>
      val rs = c.createStatement().executeQuery("SELECT current_user")
      rs.next()
      rs.getString(1)
    }

  private def thrown(body: => Any): Throwable =
    try { body; fail("expected a failure") }
    catch { case t: Throwable => t }

  "SqlDriverCall" should {

    "pass runtime failures and interrupts through unchanged" in {
      Seq(new OutOfMemoryError("fake"), new StackOverflowError("fake"), new InterruptedException("fake")).foreach { failure =>
        thrown(SqlDriverCall(throw failure)) shouldBe theSameInstanceAs(failure)
        thrown(SqlDriverCall.attempt(throw failure)) shouldBe theSameInstanceAs(failure)
        thrown(SqlDriverCall.cleanup(throw failure)) shouldBe theSameInstanceAs(failure)
      }
    }
  }

  "the login methods of a postgresql source" should {

    "all connect as before: trust, password, md5 and scram" in {
      val postgres = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
      try {
        val logins = Seq("login_trust" -> "trust", "login_password" -> "password", "login_md5" -> "md5", "login_scram" -> "scram-sha-256")
        Using.resource(postgres.getPostgresDatabase.getConnection) { admin =>
          val st = admin.createStatement()
          logins.foreach { case (user, method) =>
            st.execute(s"SET password_encryption = '${if (method == "md5") "md5" else "scram-sha-256"}'")
            st.execute(s"CREATE ROLE $user LOGIN PASSWORD 'secret-$user'")
          }
          val directory = st.executeQuery("SHOW data_directory")
          directory.next()
          val rules = logins.map { case (user, method) => s"host all $user 127.0.0.1/32 $method" } :+ "host all all 127.0.0.1/32 trust"
          Files.writeString(Paths.get(directory.getString(1), "pg_hba.conf"), rules.mkString("", "\n", "\n"))
          st.execute("SELECT pg_reload_conf()")
        }
        // The reload is asynchronous: wait (bounded) until a wrong password is refused, which also shows the rules are in force.
        def refused(user: String) = Try(connect(postgresql(postgres.getPort, user, "wrong")).close()).isFailure
        val deadline = System.nanoTime() + 5000000000L
        while (!refused("login_password") && System.nanoTime() < deadline) Thread.sleep(50)
        Seq("login_password", "login_md5", "login_scram").foreach { user =>
          intercept[SQLException](connect(postgresql(postgres.getPort, user, "wrong")))
        }
        logins.foreach { case (user, _) => currentUser(connect(postgresql(postgres.getPort, user, s"secret-$user"))) shouldBe user }
      } finally postgres.close()
    }
  }

  "the connection properties" should {

    def properties(dialect: String) =
      SqlConnectorDriver.connectionProperties(SqlSourceConfig(dialect, "db.example.com", 1, "db", "u", "p", "SELECT 1"))

    "carry the one excluded login method for postgresql" in {
      properties("postgresql").getProperty("requireAuth") shouldBe "!sspi"
    }

    "switch off no mysql login method" in {
      Seq("disabledAuthenticationPlugins", "defaultAuthenticationPlugin", "disableMariaDbAuthentication").foreach {
        key => properties("mysql").getProperty(key) shouldBe null
      }
      // HEL-2256: two login methods are replaced, not switched off, by subclasses that run the driver's own step.
      properties("mysql").getProperty("authenticationPlugins") shouldBe
        s"${classOf[SqlLdapSaslPlugin].getName},${classOf[SqlKerberosPlugin].getName}"
    }
  }
}
