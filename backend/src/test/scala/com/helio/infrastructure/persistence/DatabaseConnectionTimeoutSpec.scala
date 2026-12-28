package com.helio.infrastructure.persistence

import com.typesafe.config.{Config, ConfigFactory}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.hikaricp.HikariCPJdbcDataSource

/** HEL-750: both database pools give up on acquiring a connection after 5 s, not after HikariCP's default of 30 s, so an unreachable
 *  database is a fast, clean failure instead of requests hanging.
 *
 *  Reads the shipped `application.conf` and builds each pool through the same `forConfig` call [[Database]] makes, then asks the pool for
 *  its own limit. Only the address and the sign-in are replaced, with a loopback port that nothing listens on. The loaded config is never
 *  put into a failure message: it can hold values from the environment. */
class DatabaseConnectionTimeoutSpec extends AnyWordSpec with Matchers {

  /** The shipped config, with every stanza's address and sign-in replaced. The privileged stanza copies the parent's values when the file
   *  is resolved, so it needs its own replacement. */
  private lazy val config: Config = {
    val dead = Seq("helio.db", "helio.db.privileged").map { stanza =>
      s"""$stanza.url = "jdbc:postgresql://127.0.0.1:1/helio"
         |$stanza.user = ""
         |$stanza.password = ""
         |""".stripMargin
    }.mkString
    ConfigFactory.parseString(dead).withFallback(ConfigFactory.load())
  }

  private def poolConnectionTimeoutMillis(path: String): Long = {
    val db = JdbcBackend.Database.forConfig(path, config)
    try
      db.source match {
        case hikari: HikariCPJdbcDataSource => hikari.ds.getConnectionTimeout
        case other                          => fail(s"$path is not a HikariCP pool: ${other.getClass.getName}")
      }
    finally db.close()
  }

  "the pool Database.initApp opens (helio.db)" should {
    "give up on acquiring a connection after 5 s" in {
      poolConnectionTimeoutMillis("helio.db") shouldBe 5000L
    }
  }

  "the pool Database.initPrivileged opens (helio.db.privileged)" should {
    "give up on acquiring a connection after 5 s" in {
      poolConnectionTimeoutMillis("helio.db.privileged") shouldBe 5000L
    }
  }
}
