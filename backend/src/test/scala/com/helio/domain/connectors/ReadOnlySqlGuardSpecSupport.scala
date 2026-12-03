package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** Dialect names, expected messages and the dialect-tagged test registrars shared by the ReadOnlySqlGuard specs. */
trait ReadOnlySqlGuardSpecSupport { self: AnyWordSpec with Matchers =>

  protected val Pg    = "postgresql"
  protected val Mysql = "mysql"

  /** The previous `SqlConnectorDriver.checkQuery`, copied verbatim as the compat oracle. */
  protected val oldRegex = """(?i)\b(CREATE|DROP|ALTER|DELETE|INSERT|UPDATE|TRUNCATE)\b""".r
  protected def oldAccepts(q: String): Boolean = oldRegex.findFirstIn(q).isEmpty

  protected val oldMessage =
    "Query contains DDL/DML keywords (CREATE, DROP, ALTER, DELETE, INSERT, UPDATE, TRUNCATE) which are not permitted"
  protected val stackedMessage = "Query must be a single statement: statements separated by ';' are not permitted"
  protected val intoMessage    = "Query must be read-only: SELECT ... INTO and other INTO clauses are not permitted"
  protected val unterminatedMessage =
    "Query could not be checked: it contains an unterminated string, quoted identifier or comment"
  protected val execCommentMessage =
    "Query contains a MySQL executable comment (/*! or /*M!), which is not permitted: remove the comment"
  protected def keywordMessage(k: String) = s"Query must be read-only: $k statements are not permitted"

  protected def compat(dialect: String, queries: Seq[String]): Unit =
    queries.foreach { q =>
      s"[$dialect] keeps accepting (old accepts AND new accepts): $q" in {
        withClue("the compat corpus entry must be one the OLD regex accepted: ") { oldAccepts(q) shouldBe true }
        ReadOnlySqlGuard.check(q, dialect) shouldBe Right(())
      }
    }

  protected def evasion(dialect: String, queries: Seq[String]): Unit =
    queries.foreach { q =>
      s"[$dialect] rejects: $q" in {
        ReadOnlySqlGuard.check(q, dialect).isLeft shouldBe true
      }
    }

  protected def rejectedWith(dialect: String, message: String, queries: Seq[String]): Unit =
    queries.foreach { q =>
      s"[$dialect] rejects with '${message.take(40)}...': $q" in {
        ReadOnlySqlGuard.check(q, dialect) shouldBe Left(message)
      }
    }
}
